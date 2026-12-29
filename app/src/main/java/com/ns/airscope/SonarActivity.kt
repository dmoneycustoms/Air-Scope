package com.ns.airscope

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import com.ns.airscope.senses.SonarEngine
import com.ns.airscope.sensor.SonarIO
import kotlin.concurrent.thread

/** Near-ultrasonic movement sensing with the speaker and microphone. */
class SonarActivity : Activity() {
    private val engine = SonarEngine()
    private val speaker = SonarIO(engine)
    @Volatile private var listening = false
    private var reader: Thread? = null
    private lateinit var screen: Screen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen = Screen(this)
        setContentView(screen)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
    }

    override fun onPause() {
        listening = false
        reader?.join(800)
        speaker.stop()
        super.onPause()
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        if (listening || !speaker.start()) return
        val size = maxOf(
            AudioRecord.getMinBufferSize(SonarEngine.FS, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
            32768
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SonarEngine.FS,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            speaker.stop()
            return
        }
        listening = true
        reader = thread {
            val pcm = ShortArray(2048)
            record.startRecording()
            while (listening) {
                val n = record.read(pcm, 0, pcm.size)
                if (n < 0) break
                engine.push(pcm, n)
                screen.postInvalidate()
            }
            record.stop()
            record.release()
        }
    }

    private inner class Screen(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.rgb(4, 6, 10))
            val shot = engine.snapshot()
            paint.textSize = width / 24f
            paint.color = Color.WHITE
            canvas.drawText("SONAR · keep volume low (pets hear this)", 30f, 100f, paint)
            canvas.drawText(shot.note, 30f, 170f, paint)
            val motion = shot.motionDb ?: return
            val bar = width.toFloat() / motion.size
            val floor = height * 0.7f
            paint.color = Color.rgb(62, 230, 209)
            for (i in motion.indices) {
                val tall = motion[i].coerceIn(0f, 30f) / 30f * height * 0.4f
                canvas.drawRect(i * bar, floor - tall, (i + 1) * bar - 2, floor, paint)
            }
            paint.color = Color.WHITE
            canvas.drawText("near", 30f, floor + 60, paint)
            canvas.drawText("%.1f m".format(shot.nb * shot.mPerBin), width - 160f, floor + 60, paint)
            shot.targets?.take(3)?.forEachIndexed { i, t ->
                canvas.drawText(
                    "${t.kind} at %.2f m, %.1f cm/s".format(t.rangeM, t.velCms),
                    30f, floor + 140 + i * 70, paint
                )
            }
        }
    }
}
