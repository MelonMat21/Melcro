package com.example.melcro

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.IntentCompat
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Holds the newest picture of the screen while the user allows it. Everything here runs on the main thread. */
class CaptureService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null

    // Android only sends a frame when the screen changes, so the last one has to be kept.
    private var latest: Image? = null

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must come first: Android 14 refuses the projection until the service is in the foreground.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification())
        }
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, CONSENT, Intent::class.java) }
        if (consent != null && projection == null) begin(consent)
        if (projection == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun begin(consent: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        projection = manager.getMediaProjection(Activity.RESULT_OK, consent)?.also {
            it.registerCallback(callback, handler)
            val size = displaySize()
            display = it.createVirtualDisplay(
                "Melcro", size.width.toInt(), size.height.toInt(), resources.configuration.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, newReader(size).surface, null, handler,
            )
            current = this
            _running.value = true
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val size = displaySize()
        val old = reader ?: return
        if (old.width == size.width.toInt() && old.height == size.height.toInt()) return
        latest?.close()
        latest = null
        display?.resize(size.width.toInt(), size.height.toInt(), newConfig.densityDpi)
        display?.surface = newReader(size).surface
        old.close()
    }

    private fun newReader(size: Screen) =
        ImageReader.newInstance(size.width.toInt(), size.height.toInt(), PixelFormat.RGBA_8888, 3).also {
            reader = it
            it.setOnImageAvailableListener({ source ->
                // A late frame from before a rotation must not replace a newer one.
                if (source === reader) source.acquireLatestImage()?.let { image ->
                    latest?.close()
                    latest = image
                }
            }, handler)
        }

    private fun copyLatest(): Bitmap? {
        val image = latest ?: return null
        val plane = image.planes[0]
        // Rows can be padded at the end, so copy with the padding and cut it off.
        val padded = createBitmap(plane.rowStride / plane.pixelStride, image.height)
        padded.copyPixelsFromBuffer(plane.buffer.rewind())
        return Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
    }

    override fun onDestroy() {
        current = null
        _running.value = false
        display?.release()
        latest?.close()
        latest = null
        reader?.close()
        reader = null
        projection?.unregisterCallback(callback)
        projection?.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.capture_channel), NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(getString(R.string.capture_notification))
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
    }

    companion object {
        private const val CONSENT = "consent"
        private const val CHANNEL = "capture"

        @Suppress("StaticFieldLeak") // Cleared in onDestroy.
        private var current: CaptureService? = null
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context, consent: Intent) {
            context.startForegroundService(Intent(context, CaptureService::class.java).putExtra(CONSENT, consent))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CaptureService::class.java))
        }

        /** The whole screen as it looks now, or null if screen reading is off. */
        fun grab(): Bitmap? = current?.copyLatest()
    }
}
