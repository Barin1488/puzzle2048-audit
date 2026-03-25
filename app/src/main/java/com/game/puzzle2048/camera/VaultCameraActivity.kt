package com.game.puzzle2048.camera

import com.game.puzzle2048.BuildConfig
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.os.Bundle
import android.os.Looper
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.game.puzzle2048.App
import com.game.puzzle2048.R
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.location.LocationWarmupManager
import com.game.puzzle2048.storage.PhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import com.google.android.gms.location.*
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume

/**
 * Камера хранилища.
 * Захват фото → обработка в памяти → шифрование → сохранение.
 * Фото НИКОГДА не сохраняется на диск в открытом виде.
 *
 * Улучшения:
 * - GPS: requestLocationUpdates с таймаутом, coarse fallback
 * - Переключение передняя/задняя камера
 * - Вспышка: OFF → ON → AUTO
 * - Авто-блокировка 5 мин
 */
class VaultCameraActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MASTER_KEY = "master_key_bytes"
        const val EXTRA_SALT = "salt_bytes"
        const val EXTRA_PASSWORD = "password"
    }

    private lateinit var previewView: PreviewView
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var imageCapture: ImageCapture? = null
    private var masterKey: SecretKeySpec? = null
    private var currentLocation: Location? = null
    private var cameraProvider: ProcessCameraProvider? = null

    // Переключение камеры
    private var useFrontCamera = false

    // Вспышка: 0=OFF, 1=ON, 2=AUTO
    private var flashMode = ImageCapture.FLASH_MODE_OFF

    // GPS
    private var locationCallback: LocationCallback? = null
    private var gpsStatusView: TextView? = null
    private var locationWarmupJob: Job? = null

    private val db by lazy { VaultDatabase.getInstance(this) }
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val cameraGranted = permissions[Manifest.permission.CAMERA] ?: false
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false

        if (cameraGranted) {
            startCamera()
        } else {
            Toast.makeText(this, "Необходимо разрешение камеры", Toast.LENGTH_SHORT).show()
            finish()
        }

        if (fineGranted || coarseGranted) {
            startLocationUpdates(fineGranted)
        } else {
            gpsStatusView?.text = "📍 Геоданные отключены"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // FLAG_SECURE: запрет скриншотов и показа в Recent Apps
        if (!BuildConfig.IS_DEMO) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContentView(R.layout.activity_camera)

        previewView = findViewById(R.id.previewView)
        gpsStatusView = findViewById(R.id.tvGpsStatus)
        cameraExecutor = Executors.newSingleThreadExecutor()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        currentLocation = LocationWarmupManager.getPreciseLocation() ?: LocationWarmupManager.getLatestLocation()
        updateGpsStatus(currentLocation)

        // Мастер-ключ из App кэша (или из Intent для совместимости)
        masterKey = App.cachedMasterKey
        if (masterKey == null) {
            val password = intent.getStringExtra(EXTRA_PASSWORD)
            if (password != null) {
                val crypto = CryptoManager(this)
                masterKey = crypto.getMasterKey(password)
            }
        }

        if (masterKey == null) {
            Toast.makeText(this, "Ошибка авторизации", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Запрашиваем разрешения
        permissionLauncher.launch(arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ))

        // Кнопка съёмки
        findViewById<android.view.View>(R.id.btnCapture).setOnClickListener {
            takePhoto()
        }

        // Кнопка закрыть
        findViewById<android.view.View>(R.id.btnClose).setOnClickListener {
            finish()
        }

        // Кнопка переключения камеры
        findViewById<ImageButton>(R.id.btnFlipCamera).setOnClickListener {
            useFrontCamera = !useFrontCamera
            startCamera()
        }

        // Кнопка вспышки
        findViewById<ImageButton>(R.id.btnFlash).setOnClickListener {
            toggleFlash()
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setFlashMode(flashMode)
                .build()

            val cameraSelector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            try {
                cameraProvider?.unbindAll()
                cameraProvider?.bindToLifecycle(this, cameraSelector, preview, imageCapture)
            } catch (e: Exception) {
                // Если фронтальная камера недоступна, вернуться к задней
                if (useFrontCamera) {
                    useFrontCamera = false
                    try {
                        cameraProvider?.unbindAll()
                        cameraProvider?.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                    } catch (e2: Exception) {
                        Toast.makeText(this, "Ошибка камеры", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, "Ошибка камеры", Toast.LENGTH_SHORT).show()
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Переключить режим вспышки: OFF → ON → AUTO → OFF */
    private fun toggleFlash() {
        flashMode = when (flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO
            else -> ImageCapture.FLASH_MODE_OFF
        }
        imageCapture?.flashMode = flashMode

        val flashBtn = findViewById<ImageButton>(R.id.btnFlash)
        val label = when (flashMode) {
            ImageCapture.FLASH_MODE_ON -> "ВКЛ"
            ImageCapture.FLASH_MODE_AUTO -> "АВТО"
            else -> "ВЫКЛ"
        }
        flashBtn.contentDescription = "Вспышка: $label"
        flashBtn.setImageResource(when (flashMode) {
            ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.drawable.ic_flash_on
            else -> R.drawable.ic_flash_off
        })

        // Показать текст статуса вспышки кратко
        Toast.makeText(this, "Вспышка: ${when (flashMode) {
            ImageCapture.FLASH_MODE_ON -> "ВКЛ"
            ImageCapture.FLASH_MODE_AUTO -> "АВТО"
            else -> "ВЫКЛ"
        }}", Toast.LENGTH_SHORT).show()
    }

    /**
     * Запуск непрерывного получения GPS.
     * Использует FINE если доступно, иначе COARSE (вышки/WiFi).
     */
    private fun startLocationUpdates(hasFinePermission: Boolean) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            gpsStatusView?.text = "📍 Геоданные отключены"
            return
        }

        val priority = if (hasFinePermission) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }

        val request = LocationRequest.Builder(priority, 3000L)
            .setWaitForAccurateLocation(hasFinePermission)
            .setMinUpdateIntervalMillis(1000L)
            .setMaxUpdateDelayMillis(2000L)
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation
                if (loc != null) {
                    currentLocation = Location(loc)
                    runOnUiThread { updateGpsStatus(currentLocation) }
                } else if (currentLocation == null) {
                    runOnUiThread { updateGpsStatus(null) }
                }
            }

            override fun onLocationAvailability(availability: LocationAvailability) {
                if (!availability.isLocationAvailable && currentLocation == null) {
                    runOnUiThread {
                        gpsStatusView?.text = "📍 Поиск координат..."
                    }
                }
            }
        }

        fusedLocationClient.requestLocationUpdates(request, locationCallback!!, Looper.getMainLooper())

        // Также получить последнюю известную локацию как начальную
        fusedLocationClient.lastLocation.addOnSuccessListener { location ->
            if (location != null && currentLocation == null) {
                currentLocation = Location(location)
                updateGpsStatus(currentLocation)
            }
        }

        warmUpLocation(hasFinePermission)
    }

    private fun updateGpsStatus(location: Location?) {
        gpsStatusView?.text = if (!hasLocationPermission()) {
            "📍 Геоданные отключены"
        } else if (location != null) {
            val lat = String.format(Locale.US, "%.4f", location.latitude)
            val lon = String.format(Locale.US, "%.4f", location.longitude)
            val acc = String.format(Locale.US, "%.0f", location.accuracy)
            "📍 $lat, $lon (±${acc}m)"
        } else {
            "📍 Поиск точной GPS-координаты..."
        }
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        masterKey ?: return

        ioScope.launch {
            val captureLocation = resolveLocationForCapture()
            withContext(Dispatchers.Main) {
                capture.takePicture(
                    ContextCompat.getMainExecutor(this@VaultCameraActivity),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(imageProxy: ImageProxy) {
                            processPhoto(imageProxy, captureLocation)
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Toast.makeText(
                                this@VaultCameraActivity,
                                getString(R.string.photo_capture_error),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            }
        }
    }

    /**
     * Обработка фото полностью в памяти:
     * ImageProxy → Bitmap (с учётом вращения) → удалить EXIF → водяной знак → передать в редактор.
     * Geocoding выполняется в IO-потоке (один раз) для избежания ANR.
     */
    private fun processPhoto(imageProxy: ImageProxy, captureLocation: Location?) {
        val buffer = imageProxy.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val location = captureLocation?.let(::Location) ?: currentLocation?.let(::Location)
        imageProxy.close()

        // Вся тяжёлая работа — в IO-потоке
        ioScope.launch {
            try {
                var originalBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                Arrays.fill(bytes, 0)

                // Применить вращение камеры (сенсор часто повёрнут на 90°)
                if (rotationDegrees != 0 && originalBitmap != null) {
                    val matrix = Matrix()
                    matrix.postRotate(rotationDegrees.toFloat())
                    val rotated = Bitmap.createBitmap(
                        originalBitmap, 0, 0,
                        originalBitmap.width, originalBitmap.height,
                        matrix, true
                    )
                    if (rotated !== originalBitmap) {
                        originalBitmap.recycle()
                        originalBitmap = rotated
                    }
                }

                val processor = PhotoProcessor(this@VaultCameraActivity)
                val cleanBitmap = processor.stripExif(originalBitmap)
                originalBitmap.recycle()

                // Geocoding — один раз, в IO-потоке (не на main thread → без ANR)
                val address = location?.let { loc ->
                    try {
                        val geocoder = android.location.Geocoder(this@VaultCameraActivity, Locale.getDefault())
                        @Suppress("DEPRECATION")
                        val addresses = geocoder.getFromLocation(loc.latitude, loc.longitude, 1)
                        addresses?.firstOrNull()?.getAddressLine(0)
                    } catch (_: Exception) { null }
                }

                // Водяной знак + крестик (адрес передаём параметром — без повторного geocoding)
                val watermarkedBitmap = processor.addWatermark(cleanBitmap, location, address)
                cleanBitmap.recycle()

                val outputStream = ByteArrayOutputStream()
                watermarkedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, outputStream)
                watermarkedBitmap.recycle()
                val photoBytes = outputStream.toByteArray()

                // Передать в редактор
                PhotoEditorActivity.pendingPhotoBytes = photoBytes
                PhotoEditorActivity.pendingLocation = location
                PhotoEditorActivity.pendingAddress = address

                withContext(Dispatchers.Main) {
                    val intent = Intent(this@VaultCameraActivity, PhotoEditorActivity::class.java)
                    startActivity(intent)
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@VaultCameraActivity, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Авто-блокировка: сброс таймера при касании */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        App.resetAutoLockTimer()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (App.isAutoLockExpired()) {
            App.lockVault()
            finish()
            return
        }
        App.resetAutoLockTimer()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Остановить GPS обновления
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        locationWarmupJob?.cancel()
        cameraExecutor.shutdown()
        ioScope.cancel()
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun resolveLocationForCapture(): Location? {
        LocationWarmupManager.getPreciseLocation()?.let {
            currentLocation = Location(it)
            return Location(it)
        }
        currentLocation?.let {
            if (it.hasAccuracy() && it.accuracy <= 25f) {
                return Location(it)
            }
        }
        if (!hasLocationPermission()) {
            return null
        }

        val lastKnown = LocationWarmupManager.getLatestLocation() ?: getLastKnownLocation()
        if (lastKnown != null) {
            currentLocation = Location(lastKnown)
            withContext(Dispatchers.Main) { updateGpsStatus(currentLocation) }
            if (!lastKnown.hasAccuracy() || lastKnown.accuracy <= 25f) {
                return lastKnown
            }
        }

        withContext(Dispatchers.Main) {
            gpsStatusView?.text = "📍 Уточнение точной GPS-координаты..."
        }

        val singleFix = withTimeoutOrNull(4500L) {
            requestSingleLocation()
        }

        if (singleFix != null) {
            currentLocation = Location(singleFix)
            withContext(Dispatchers.Main) { updateGpsStatus(currentLocation) }
        }

        return singleFix
    }

    private fun warmUpLocation(hasFinePermission: Boolean) {
        locationWarmupJob?.cancel()
        locationWarmupJob = ioScope.launch {
            val cached = LocationWarmupManager.getPreciseLocation() ?: LocationWarmupManager.getLatestLocation() ?: getLastKnownLocation()
            if (cached != null && currentLocation == null) {
                currentLocation = Location(cached)
                withContext(Dispatchers.Main) { updateGpsStatus(currentLocation) }
            }

            if (currentLocation == null || (currentLocation?.hasAccuracy() == true && currentLocation!!.accuracy > 25f)) {
                val preciseFix = withTimeoutOrNull(if (hasFinePermission) 4500L else 2500L) {
                    requestSingleLocation()
                }
                if (preciseFix != null) {
                    currentLocation = Location(preciseFix)
                    withContext(Dispatchers.Main) { updateGpsStatus(currentLocation) }
                }
            }
        }
    }

    private suspend fun getLastKnownLocation(): Location? = suspendCancellableCoroutine { continuation ->
        fusedLocationClient.lastLocation
            .addOnSuccessListener { location ->
                if (continuation.isActive) {
                    continuation.resume(location?.let(::Location))
                }
            }
            .addOnFailureListener {
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
    }

    private suspend fun requestSingleLocation(): Location? = suspendCancellableCoroutine { continuation ->
        val priority = if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        val cancellationTokenSource = CancellationTokenSource()
        continuation.invokeOnCancellation { cancellationTokenSource.cancel() }

        fusedLocationClient.getCurrentLocation(priority, cancellationTokenSource.token)
            .addOnSuccessListener { location ->
                if (continuation.isActive) {
                    continuation.resume(location?.let(::Location))
                }
            }
            .addOnFailureListener {
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
    }
}
