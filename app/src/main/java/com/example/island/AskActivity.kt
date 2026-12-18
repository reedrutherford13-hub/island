package com.example.island

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

// invisible screen: tap the Ask Jarvis icon (or the side button, or the tile) and the orb pops up
class AskActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Settings.canDrawOverlays(this)) {
            val i = Intent(this, OrbActivity::class.java)
            i.putExtra("tab", 3)
            startActivity(i)
            finish()
            return
        }
        val svc = JarvisService.instance
        if (svc != null) {
            svc.orb.show(true)
        } else {
            JarvisService.start(this, true)
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
