package com.espelho.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket

class ScreenService : Service() {
    @Volatile private var frame: ByteArray? = null
    @Volatile private var running = false
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var server: ServerSocket? = null
    private var thread: HandlerThread? = null
    private var pin = "0000"

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null || i.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        pin = i.getStringExtra("pin") ?: "0000"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("e", "Espelho", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "e").setContentTitle("Espelho")
            .setContentText("Compartilhando a tela").setSmallIcon(android.R.drawable.ic_menu_share).build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)

        @Suppress("DEPRECATION")
        val data: Intent = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra("data", Intent::class.java)
            else i.getParcelableExtra("data")) ?: run { stopSelf(); return START_NOT_STICKY }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(i.getIntExtra("code", Activity.RESULT_OK), data)
        thread = HandlerThread("cap").also { it.start() }
        val h = Handler(thread!!.looper)
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, h)

        val dm = resources.displayMetrics
        val s = minOf(1.0, 1280.0 / maxOf(dm.widthPixels, dm.heightPixels))
        val w = (dm.widthPixels * s).toInt(); val ht = (dm.heightPixels * s).toInt()
        reader = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2)
        var last = 0L
        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - last < 80) return@setOnImageAvailableListener
                last = now
                val p = img.planes[0]
                val bmp = Bitmap.createBitmap(p.rowStride / p.pixelStride, ht, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(p.buffer)
                val out = ByteArrayOutputStream()
                Bitmap.createBitmap(bmp, 0, 0, w, ht).compress(Bitmap.CompressFormat.JPEG, 60, out)
                frame = out.toByteArray()
            } finally { img.close() }
        }, h)
        display = projection!!.createVirtualDisplay("espelho", w, ht, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, h)

        running = true
        Thread {
            try {
                server = ServerSocket(8080)
                while (running) { val c = server!!.accept(); Thread { serve(c) }.start() }
            } catch (_: Exception) {}
        }.start()
        return START_NOT_STICKY
    }

    private fun serve(s: Socket) {
        try {
            val inp = s.getInputStream().bufferedReader()
            val path = inp.readLine()?.split(" ")?.getOrNull(1)
            if (path == null) { s.close(); return }
            while (inp.readLine()?.isNotEmpty() == true) {}
            val out = s.getOutputStream()
            if (!path.contains("k=$pin")) {
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
                s.close(); return
            }
            if (path.startsWith("/stream")) {
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=f\r\n" +
                    "Cache-Control: no-store\r\n\r\n").toByteArray())
                var sent: ByteArray? = null
                while (running) {
                    val f = frame
                    if (f == null || f === sent) { Thread.sleep(30); continue }
                    out.write("--f\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.size}\r\n\r\n".toByteArray())
                    out.write(f); out.write("\r\n".toByteArray()); out.flush(); sent = f
                }
            } else {
                val html = "<!doctype html><meta name=viewport content='width=device-width'><title>Espelho</title>" +
                    "<body style='margin:0;background:#050909;display:grid;place-items:center;height:100vh'>" +
                    "<img src='/stream?k=$pin' style='max-width:100%;max-height:100vh' ondblclick='document.documentElement.requestFullscreen()'>"
                val b = html.toByteArray()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray())
                out.write(b); out.flush()
            }
        } catch (_: Exception) {
        } finally {
            try { s.close() } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        display?.release(); reader?.close(); projection?.stop(); thread?.quitSafely()
        super.onDestroy()
    }
}
