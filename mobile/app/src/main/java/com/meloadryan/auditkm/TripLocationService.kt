package com.meloadryan.auditkm

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

internal data class TrackingState(
    val tripId: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val count: Int = 0,
    val lastRecordedAt: Instant? = null,
    val provider: String? = null,
    val accuracyMeters: Float? = null,
    val confirmedCount: Int = 0,
    val syncError: String = "",
    val error: String = ""
)

class TripLocationService : Service() {
    private lateinit var locationManager: LocationManager
    private lateinit var worker: HandlerThread
    private val main = Handler(Looper.getMainLooper())
    private var activeTrip: Int? = null
    private var listener: LocationListener? = null
    private val uploader = Executors.newSingleThreadScheduledExecutor()

    override fun onCreate() {
        super.onCreate()
        locationManager = requireNotNull(getSystemService(LocationManager::class.java))
        worker = HandlerThread("AuditKmLocation").apply { start() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP_ACTION) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (activeTrip != null) return START_NOT_STICKY

        val tripId = intent?.getIntExtra(EXTRA_TRIP_ID, 0) ?: 0
        if (tripId <= 0) {
            stopSelf()
            return START_NOT_STICKY
        }

        val session = pendingSession
        pendingSession = null

        try {
            val manager = requireNotNull(getSystemService(NotificationManager::class.java))
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Coleta de localização", NotificationManager.IMPORTANCE_LOW)
            )
            val openApp = PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val stopTracking = PendingIntent.getService(
                this, 0, Intent(this, TripLocationService::class.java).setAction(STOP_ACTION),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("AuditKm · Coleta de localização")
                .setContentText("Viagem #$tripId")
                .setContentIntent(openApp)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Parar coleta", stopTracking).build())
                .build()

            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            check(ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED) { "Autorize a localização precisa para usar o GPS." }
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { locationManager.isProviderEnabled(it) }
            check(providers.isNotEmpty()) {
                "Ative a localização do celular para iniciar a coleta."
            }

            val startedAtNanos = SystemClock.elapsedRealtimeNanos()
            var lastSavedNanos = startedAtNanos
            var hasSaved = false

            check(session != null) { "Entre novamente antes de iniciar a coleta." }
            FinishSyncJobService.scheduleRecovery(applicationContext)
            activeTrip = tripId
            state.value = TrackingState(tripId = tripId)
            val callback = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    val positionNanos = location.elapsedRealtimeNanos
                    if (positionNanos < startedAtNanos ||
                        (hasSaved && positionNanos - lastSavedNanos < 9_000_000_000L)
                    ) return

                    val recordedAt = Instant.ofEpochMilli(location.time)

                    try {
                        val point = JSONObject()
                            .put("point_id", UUID.randomUUID().toString())
                            .put("latitude", location.latitude)
                            .put("longitude", location.longitude)
                            .put("accuracy_m", if (location.hasAccuracy()) location.accuracy else JSONObject.NULL)
                            .put("recorded_at", recordedAt.toString())

                        TripPointQueue.append(this@TripLocationService, tripId, point)
                        // Falha no cache de tela nao invalida um ponto ja salvo na fila.
                        runCatching { TripRecoveryStore.savePosition(this@TripLocationService, session.username, tripId, point) }
                            .onFailure { main.post {
                                if (activeTrip == tripId) state.value = state.value.copy(
                                    error = "Ponto salvo na fila. Não foi possível guardar a posição para reabrir a tela."
                                )
                            } }

                        hasSaved = true
                        lastSavedNanos = positionNanos
                        main.post {
                            if (activeTrip == tripId) {
                                val current = state.value
                                state.value = current.copy(
                                    count = current.count + 1,
                                    lastRecordedAt = recordedAt,
                                    latitude = location.latitude,
                                    longitude = location.longitude,
                                    provider = location.provider,
                                    accuracyMeters = location.accuracy.takeIf { location.hasAccuracy() }
                                )
                            }
                        }
                    } catch (_: Exception) {
                        main.post {
                            if (activeTrip == tripId) {
                                state.value = state.value.copy(error = "Não foi possível salvar a posição no celular.")
                                stopSelf()
                            }
                        }
                    }
                }

                override fun onProviderDisabled(provider: String) {
                    main.post {
                        if (activeTrip == tripId && providers.none(locationManager::isProviderEnabled)) {
                            state.value = state.value.copy(error = "A localização do celular foi desligada.")
                            stopSelf()
                        }
                    }
                }

                override fun onProviderEnabled(provider: String) = Unit

                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            listener = callback
            for (provider in providers) {
                locationManager.requestLocationUpdates(provider, 10_000L, 0f, callback, worker.looper)
            }
            uploader.scheduleWithFixedDelay(
                {
                    try {
                        val confirmed = session.syncTripPoints(applicationContext, tripId, maxBatches = 1)
                        main.post {
                            if (activeTrip == tripId) {
                                val current = state.value
                                state.value = current.copy(
                                    confirmedCount = current.confirmedCount + confirmed,
                                    syncError = ""
                                )
                            }
                        }
                    } catch (_: Exception) {
                        main.post {
                            if (activeTrip == tripId) {
                                state.value = state.value.copy(
                                    syncError = "Envio pendente. O app vai tentar novamente."
                                )
                            }
                        }
                    }
                },
                5L,
                15L,
                TimeUnit.SECONDS
            )
        } catch (failure: Exception) {
            state.value = TrackingState(error = failure.message ?: "Não foi possível iniciar a coleta.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        listener?.let(locationManager::removeUpdates)
        activeTrip = null
        worker.quitSafely()
        uploader.shutdown()
        state.value = state.value.copy(tripId = null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        internal var pendingSession: DriverSession? = null
        internal val state = mutableStateOf(TrackingState())
        internal const val EXTRA_TRIP_ID = "trip_id"
        private const val STOP_ACTION = "com.meloadryan.auditkm.STOP_TRACKING"
        private const val CHANNEL = "auditkm_location"
        private const val NOTIFICATION_ID = 45
    }
}

