package com.example.llama

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import android.widget.Toast

class HappyControlService : AccessibilityService() {

    private var button: TextView? = null
    private var recognizer: SpeechRecognizer? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onServiceConnected() {
        instance = this
        showButton()
    }

    override fun onDestroy() {
        instance = null
        recognizer?.destroy()
        button?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        button = null
        super.onDestroy()
    }

    private fun showButton() {
        if (button != null) return
        val size = (48 * resources.displayMetrics.density).toInt()
        val view = TextView(this).apply {
            text = "H"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setOnClickListener { listen() }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        button = view
        paint(false)
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(view, params)
    }

    private fun paint(listening: Boolean) {
        button?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (listening) Color.RED else 0xCC00E5FF.toInt())
        }
    }

    private fun listen() {
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    paint(false)
                    val said = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.lowercase()
                        ?.removePrefix("happy")
                        ?.trim()
                        .orEmpty()
                    run(said)
                }

                override fun onError(error: Int) {
                    paint(false)
                    show("Didn't catch that (error $error)")
                }

                override fun onReadyForSpeech(params: Bundle?) { paint(true) }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            sr.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
            )
        }
    }

    private fun run(command: String) {
        when {
            command.startsWith("open ") -> openApp(command.removePrefix("open ").trim())
            command in listOf("next", "swipe", "swap", "scroll down") -> swipeUp()
            command in listOf("previous", "scroll up") -> swipeDown()
            command == "back" -> goBack()
            command == "home" -> goHome()
            command == "recents" -> openRecents()
            else -> show("Unknown command: $command")
        }
    }

    private fun openApp(name: String) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(launcher, 0).firstOrNull {
            it.loadLabel(packageManager).toString().lowercase().contains(name)
        }
        val intent = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (intent == null) {
            show("App not found")
            return
        }
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun show(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun swipe(fromY: Float, toY: Float) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = Path()
        path.moveTo(x, dm.heightPixels * fromY)
        path.lineTo(x, dm.heightPixels * toY)
        val stroke = GestureDescription.StrokeDescription(path, 0, 250)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun swipeUp() = swipe(0.75f, 0.25f)

    fun swipeDown() = swipe(0.25f, 0.75f)

    fun goBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun openRecents() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    companion object {
        var instance: HappyControlService? = null
    }
}
