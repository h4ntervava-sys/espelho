package com.espelho.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.random.Random

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var btn: Button
    private var on = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(56, 140, 56, 56) }
        box.addView(TextView(this).apply { text = "Espelho"; textSize = 34f })
        info = TextView(this).apply {
            text = "Compartilhe a tela deste celular com o PC. Conecte os dois na mesma rede Wi-Fi."
            textSize = 17f; setPadding(0, 24, 0, 48); setTextIsSelectable(true)
        }
        box.addView(info)
        btn = Button(this).apply { text = "Iniciar compartilhamento"; gravity = Gravity.CENTER }
        box.addView(btn)
        setContentView(box)
        btn.setOnClickListener {
            if (on) stopShare() else {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                @Suppress("DEPRECATION")
                startActivityForResult(mpm.createScreenCaptureIntent(), 7)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7 && res == RESULT_OK && data != null) {
            val pin = (1000 + Random.nextInt(9000)).toString()
            startForegroundService(
                Intent(this, ScreenService::class.java)
                    .putExtra("code", res).putExtra("data", data).putExtra("pin", pin)
            )
            info.text = "No navegador do PC, abra:\n\nhttp://${ip()}:8080/?k=$pin"
            btn.text = "Parar compartilhamento"; on = true
        }
    }

    private fun stopShare() {
        startService(Intent(this, ScreenService::class.java).setAction("STOP"))
        info.text = "Compartilhamento encerrado."; btn.text = "Iniciar compartilhamento"; on = false
    }

    private fun ip(): String {
        val list = NetworkInterface.getNetworkInterfaces().toList()
        for (ni in list) {
            for (addr in ni.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    return addr.hostAddress ?: "IP-DO-CELULAR"
                }
            }
        }
        return "IP-DO-CELULAR"
    }
}
