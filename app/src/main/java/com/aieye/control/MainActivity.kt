
package com.aieye.control

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView

    private val executor = Executors.newSingleThreadExecutor()
    private val processing = AtomicBoolean(false)

    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(
                FaceDetectorOptions.PERFORMANCE_MODE_FAST
            )
            .setClassificationMode(
                FaceDetectorOptions.CLASSIFICATION_MODE_ALL
            )
            .enableTracking()
            .build()

        FaceDetection.getClient(options)
    }

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                startCamera()
            } else {
                statusText.text = "Izin kamera belum diberikan"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.previewView)
        statusText = findViewById(R.id.statusText)

        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture =
            ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({

            val provider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.surfaceProvider = previewView.surfaceProvider
                }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(
                    ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                )
                .build()

            analysis.setAnalyzer(executor) { proxy ->

                val mediaImage = proxy.image

                if (mediaImage == null) {
                    proxy.close()
                    return@setAnalyzer
                }

                if (!processing.compareAndSet(false, true)) {
                    proxy.close()
                    return@setAnalyzer
                }

                val input = InputImage.fromMediaImage(
                    mediaImage,
                    proxy.imageInfo.rotationDegrees
                )

                detector.process(input)
                    .addOnSuccessListener { faces ->
                        val face = faces.maxByOrNull {
                            it.boundingBox.width().toLong() *
                            it.boundingBox.height().toLong()
                        }

                        val result = if (face == null) {
                            "WAJAH: TIDAK TERDETEKSI"
                        } else {
                            analyzeFace(face)
                        }

                        runOnUiThread {
                            statusText.text = result
                        }
                    }
                    .addOnFailureListener {
                        runOnUiThread {
                            statusText.text =
                                "Gagal membaca kamera"
                        }
                    }
                    .addOnCompleteListener {
                        processing.set(false)
                        proxy.close()
                    }
            }

            try {
                provider.unbindAll()

                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    analysis
                )

            } catch (e: Exception) {
                statusText.text = "Kamera gagal: ${e.message}"
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFace(face: Face): String {

        val left = face.leftEyeOpenProbability ?: -1f
        val right = face.rightEyeOpenProbability ?: -1f

        val yaw = face.headEulerAngleY
        val roll = face.headEulerAngleZ

        val eyesAvailable = left >= 0f && right >= 0f

        val eyeStatus = when {
            !eyesAvailable -> "BELUM TERBACA"
            left < 0.35f && right < 0.35f -> "KEDUANYA TERTUTUP"
            left > 0.65f && right > 0.65f -> "TERBUKA"
            else -> "BERUBAH"
        }

        val headDirection = when {
            yaw > 15f -> "KE KANAN"
            yaw < -15f -> "KE KIRI"
            else -> "TENGAH"
        }

        val headTilt = when {
            roll > 15f -> "MIRING"
            roll < -15f -> "MIRING"
            else -> "NORMAL"
        }

        return """
            AI EYE CONTROL: AKTIF

            Wajah: TERDETEKSI

            Mata kiri: ${"%.2f".format(left)}
            Mata kanan: ${"%.2f".format(right)}

            Kondisi mata: $eyeStatus

            Arah kepala: $headDirection
            Kemiringan: $headTilt

            Status: MEMANTAU
        """.trimIndent()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
        detector.close()
    }
}
