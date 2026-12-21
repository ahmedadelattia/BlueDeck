package com.bluedeck.wear.watch

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Plain status screen with Lock and Climate buttons. Built from views so the module needs no Compose. */
class WatchMainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Store.read(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(24, 32, 24, 32) }
        fun text(t: String, size: Float, c: Int = Color.WHITE) = TextView(this).apply { this.text = t; textSize = size; setTextColor(c); gravity = Gravity.CENTER }
        col.addView(text(s.name, 14f, Color.LTGRAY))
        col.addView(text(if (s.hasData) "${s.soc}%" else "--", 36f))
        col.addView(text(listOfNotNull(if (s.rangeMi >= 0) "${s.rangeMi} mi" else null, if (s.locked) "Locked" else "Unlocked", if (s.charging) "Charging" else null).joinToString("  "), 14f))
        if (!s.hasData) col.addView(text("Open BlueDeck on the phone to send the first update.", 12f, Color.LTGRAY))
        fun button(label: String, path: String) = Button(this).apply {
            this.text = label
            minHeight = 48
            setOnClickListener {
                CoroutineScope(Dispatchers.Main).launch {
                    val ok = Store.send(applicationContext, path)
                    Toast.makeText(applicationContext, if (ok) "Sent to phone" else "Phone not connected", Toast.LENGTH_SHORT).show()
                }
            }
        }
        col.addView(button("Lock", Paths.CMD_LOCK))
        col.addView(button(if (s.climate) "Climate off" else "Climate on", if (s.climate) Paths.CMD_CLIMATE_OFF else Paths.CMD_CLIMATE_ON))
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
