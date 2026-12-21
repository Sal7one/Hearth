package com.sal7one.hearth.quest

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.PointF
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.FaceDetector
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3

internal const val HEADSET_CAMERA = "horizonos.permission.HEADSET_CAMERA"

/** Only an anonymous direction and its clock leave the worker. No picture or face ID is retained. */
internal data class Sight(
    val timeMs: Long,
    val camera: Pose,
    val ray: Point2?,
    val confidence: Float,
    val multiple: Boolean,
    val realtime: Boolean,
    val mouths: List<Mouth>,
)

internal class QuestFaceCamera(
    private val context: Context,
    private val onSight: (Sight) -> Unit,
    private val onFailure: () -> Unit,
) : AutoCloseable {
    private val thread = HandlerThread("Hearth placement").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = context.mainExecutor
    @Volatile private var stopped = false
    @Volatile private var awaitingMain = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var pixels: Detector? = null
    private var nextFrame = 0L

    private data class Lens(
        val id: String, val size: Size, val pose: Pose, val calibration: FaceProjection, val realtime: Boolean,
    )

    private fun findLens(manager: CameraManager): Lens {
        val source = CameraCharacteristics.Key("com.meta.extra_metadata.camera_source", Int::class.java)
        val position = CameraCharacteristics.Key("com.meta.extra_metadata.position", Int::class.java)
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            if (c[source] != 0 || c[position] != 0) continue // Only the left passthrough camera.
            val sizes = c[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
                ?.getOutputSizes(ImageFormat.YUV_420_888) ?: continue
            val size = listOf(Size(640, 480), Size(800, 600), Size(1280, 960)).firstOrNull { it in sizes }
                ?: continue
            val sensor = c[CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE] ?: continue
            val intrinsics = c[CameraCharacteristics.LENS_INTRINSIC_CALIBRATION] ?: continue
            val p = c[CameraCharacteristics.LENS_POSE_TRANSLATION] ?: continue
            val q = c[CameraCharacteristics.LENS_POSE_ROTATION] ?: continue
            // Camera2's reference-to-lens rotation is in a different basis. Convert as in
            // Meta Spatial Scanner's CameraController before composing with the headset pose.
            val rotation = Quaternion(q[3], -q[0], -q[1], q[2]).inverse() * Quaternion.fromEuler(180f, 0f, 0f)
            val location = Vector3(p[0], p[1], -p[2])
            require(rotation.norm() in .95f..1.05f && location.length() < .3f)
            return Lens(id, size, Pose(location, rotation),
                FaceProjection(sensor.width(), sensor.height(), intrinsics),
                c[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE] == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME)
        }
        error("No calibrated passthrough camera")
    }

    // On Horizon OS the dedicated headset permission is narrower than generic CAMERA.
    @SuppressLint("MissingPermission")
    fun start() {
        worker.post {
            if (stopped) return@post
            runCatching {
                check(context.checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED)
                val manager = requireNotNull(context.getSystemService(CameraManager::class.java))
                val lens = findLens(manager)
                pixels = Detector()
                val frames = ImageReader.newInstance(lens.size.width, lens.size.height, ImageFormat.YUV_420_888, 3)
                reader = frames
                frames.setOnImageAvailableListener({ consume(it, lens) }, worker)
                if (!stopped) manager.openCamera(lens.id, main, callbacks(frames))
            }.onFailure { fail() }
        }
    }

    private fun callbacks(frames: ImageReader) = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            if (stopped) return camera.close()
            device = camera
            runCatching {
                val surface = frames.surface
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(surface)
                }.build()
                val listener = object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(active: CameraCaptureSession) {
                        if (stopped) return active.close()
                        session = active
                        runCatching { active.setRepeatingRequest(request, null, worker) }.onFailure { fail() }
                    }
                    override fun onConfigureFailed(active: CameraCaptureSession) {
                        active.close()
                        fail()
                    }
                }
                camera.createCaptureSession(SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(surface)), main, listener,
                ))
            }.onFailure { fail() }
        }
        override fun onDisconnected(camera: CameraDevice) { camera.close(); fail() }
        override fun onError(camera: CameraDevice, error: Int) { camera.close(); fail() }
    }

    private fun consume(frames: ImageReader, lens: Lens) {
        if (stopped) return
        runCatching {
            val detector = checkNotNull(pixels)
            val now = SystemClock.elapsedRealtime()
            val captured = (frames.acquireLatestImage() ?: return).use { image ->
                if (now < nextFrame || awaitingMain) return
                nextFrame = now + 160
                check(context.checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED)
                detector.copyLuma(image)
                if (lens.realtime) image.timestamp / 1_000_000L else now
            }
            if (stopped) return
            val result = detector.detect(lens, captured)
            awaitingMain = true
            main.execute {
                awaitingMain = false
                if (!stopped) onSight(result)
            }
        }.onFailure { fail() }
    }

    private fun fail() {
        main.execute { if (!stopped) { close(); onFailure() } }
    }

    override fun close() {
        if (stopped) return
        stopped = true
        session?.close()
        session = null
        device?.close()
        device = null
        worker.post {
            reader?.close()
            reader = null
            pixels?.close()
            pixels = null
            thread.quitSafely()
        }
    }

    /** A reusable RGB565 scratch buffer. Only luminance is needed by Android's face locator. */
    private class Detector : AutoCloseable {
        private val detector = FaceDetector(640, 480, 4)
        private val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.RGB_565)
        private val colors = IntArray(640 * 480)
        private val faces = arrayOfNulls<FaceDetector.Face>(4)

        fun copyLuma(image: Image) {
            val plane = image.planes[0]
            val luma = plane.buffer
            val stride = plane.rowStride
            val step = plane.pixelStride
            val width = image.width
            val height = image.height
            for (y in 0 until 480) {
                val start = luma.position() + y * height / 480 * stride
                for (x in 0 until 640) {
                    val level = luma.get(start + x * width / 640 * step).toInt() and 255
                    colors[y * 640 + x] = 0xff000000.toInt() or (level * 0x010101)
                }
            }
            bitmap.setPixels(colors, 0, 640, 0, 0, 640, 480)
        }

        fun detect(lens: Lens, time: Long): Sight {
            val count = try { detector.findFaces(bitmap, faces) } finally { bitmap.eraseColor(0) }
            val mouths = (0 until count).mapNotNull { i ->
                val face = faces[i]?.takeIf { it.confidence() >= .55f } ?: return@mapNotNull null
                val eyes = PointF()
                face.getMidPoint(eyes)
                val openness = mouthContrast(colors, eyes.x, eyes.y, face.eyesDistance()) ?: return@mapNotNull null
                Mouth(lens.calibration.ray(eyes.x, eyes.y), openness)
            }
            colors.fill(0)
            val single = if (count == 1) faces[0] else null
            faces.fill(null)
            val ray = single?.let {
                val point = PointF()
                it.getMidPoint(point)
                lens.calibration.ray(point.x, point.y)
            }
            return Sight(time, lens.pose, ray, single?.confidence() ?: 0f, count > 1, lens.realtime, mouths)
        }

        override fun close() {
            colors.fill(0)
            faces.fill(null)
            bitmap.recycle()
        }
    }
}
