package com.example.focustrace.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.focustrace.databinding.ActivityCameraBinding
import com.example.focustrace.sessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CameraActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SESSION_ID = "extra_session_id"
        private const val TAG = "CameraActivity"
    }

    private lateinit var binding: ActivityCameraBinding
    private val permissionHelper = PermissionHelper(this)

    private var imageCapture: ImageCapture? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var lensFacing: Int = CameraSelector.LENS_FACING_BACK
    private var flashMode: Int = ImageCapture.FLASH_MODE_OFF
    private var targetSessionId: Long = -1L
    private var isCapturing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityCameraBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.cameraRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        targetSessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        loadSessionInfo()

        binding.btnClose.setOnClickListener {
            finish()
        }

        binding.tvSkipCamera.setOnClickListener {
            val data = Intent().apply {
                putExtra("photo_skipped", true)
            }
            setResult(RESULT_OK, data)
            finish()
        }

        binding.btnFlash.setOnClickListener {
            toggleFlashMode()
        }

        binding.btnFlip.setOnClickListener {
            toggleCameraLens()
        }

        binding.btnShutter.setOnClickListener {
            if (!isCapturing) {
                takePhoto()
            }
        }

        requestCameraPermission()
    }

    private fun loadSessionInfo() {
        if (targetSessionId <= 0L) {
            binding.tvCameraStamp.text = "FocusTrace · General Study · 0m"
            return
        }
        lifecycleScope.launch {
            val session = withContext(Dispatchers.IO) {
                val sessions = sessionRepository.getSessionsByPeriod(0L, System.currentTimeMillis())
                sessions.firstOrNull { it.id == targetSessionId }
            }
            if (session != null) {
                val focusMins = session.focusMs / 60_000L
                binding.tvCameraStamp.text = "FocusTrace · ${session.subject} · ${focusMins}m"
            } else {
                binding.tvCameraStamp.text = "FocusTrace · Study · 0m"
            }
        }
    }

    private fun requestCameraPermission() {
        permissionHelper.request(arrayOf(Manifest.permission.CAMERA)) { result ->
            if (result[Manifest.permission.CAMERA] == true) {
                startCamera()
            } else {
                Toast.makeText(this, "Camera permission is required to take completion photos", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
                }

                imageCapture = ImageCapture.Builder()
                    .setFlashMode(flashMode)
                    .build()

                val cameraSelector = CameraSelector.Builder()
                    .requireLensFacing(lensFacing)
                    .build()

                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture
                )
            } catch (exc: Exception) {
                Log.e(TAG, "Use case binding failed", exc)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleCameraLens() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        startCamera()
    }

    private fun toggleFlashMode() {
        flashMode = when (flashMode) {
            ImageCapture.FLASH_MODE_OFF -> {
                Toast.makeText(this, "Flash: On", Toast.LENGTH_SHORT).show()
                ImageCapture.FLASH_MODE_ON
            }
            ImageCapture.FLASH_MODE_ON -> {
                Toast.makeText(this, "Flash: Auto", Toast.LENGTH_SHORT).show()
                ImageCapture.FLASH_MODE_AUTO
            }
            else -> {
                Toast.makeText(this, "Flash: Off", Toast.LENGTH_SHORT).show()
                ImageCapture.FLASH_MODE_OFF
            }
        }
        imageCapture?.flashMode = flashMode
    }

    private fun takePhoto() {
        val imageCap = imageCapture ?: return
        isCapturing = true
        binding.btnShutter.isEnabled = false
        binding.btnShutter.alpha = 0.5f

        val photoDir = File(filesDir, "photos")
        if (!photoDir.exists()) {
            photoDir.mkdirs()
        }
        val photoFile = File(photoDir, "session_${if (targetSessionId > 0L) targetSessionId else System.currentTimeMillis()}.jpg")

        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

        imageCap.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    isCapturing = false
                    binding.btnShutter.isEnabled = true
                    binding.btnShutter.alpha = 1.0f
                    Toast.makeText(this@CameraActivity, "Photo capture failed: ${exc.message}", Toast.LENGTH_SHORT).show()
                }

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val stampText = binding.tvCameraStamp.text?.toString().takeIf { !it.isNullOrBlank() } ?: "FocusTrace · Study · 0m"
                    lifecycleScope.launch(Dispatchers.IO) {
                        stampAndNormalizePhotoFile(this@CameraActivity, photoFile, stampText)
                        withContext(Dispatchers.Main) {
                            val savedUri = Uri.fromFile(photoFile)
                            val data = Intent().apply {
                                putExtra("photo_uri", savedUri.toString())
                            }
                            setResult(RESULT_OK, data)
                            finish()
                        }
                    }
                }
            }
        )
    }
}
