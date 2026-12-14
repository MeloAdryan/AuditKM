package com.meloadryan.auditkm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.util.Locale

internal data class StartVehicleChoice(val id: Int, val plate: String, val description: String, val currentKm: Long)

internal object StartTripData {
    fun vehicles(session: DriverSession, tripId: Int): List<StartVehicleChoice> {
        val rows = session.authenticatedRequest("/api/trips/$tripId/start-vehicles/").getJSONArray("results")
        return List(rows.length()) { index ->
            val value = rows.getJSONObject(index)
            StartVehicleChoice(value.getInt("id"), value.getString("plate"),
                "${value.optString("brand")} ${value.optString("model")}".trim(), value.getLong("current_km"))
        }.sortedBy { it.plate }
    }

    fun confirm(context: Context, session: DriverSession, tripId: Int, vehicle: StartVehicleChoice,
        kilometers: Long, photo: File): MobileTrip {
        check(!session.closed) { "Entre novamente antes de iniciar a viagem." }
        val collecting = TripLocationService.state.value.tripId
        check(collecting == null || collecting == tripId) { "Existe uma coleta ativa em outra viagem. Confira e pause essa coleta antes de iniciar." }
        check(kilometers >= vehicle.currentKm)
        check(photo.isFile && photo.length() in 1..(10L * 1024 * 1024)) { "Fotografe o hodômetro novamente. A foto deve ter até 10 MB." }
        val result = try {
            session.submitOdometer(tripId, true, kilometers, photo, vehicle.id)
        } catch (failure: Exception) {
            if (failure is ApiFailure && failure.status in setOf(401, 403)) throw failure
            val recovered = runCatching { session.authenticatedRequest("/api/trips/$tripId/") }.getOrNull()
            if (recovered != null && recovered.optString("status") == "IN_PROGRESS" &&
                recovered.optString("driver_username") == session.username &&
                recovered.optInt("vehicle") == vehicle.id && !recovered.isNull("start_km") && recovered.optLong("start_km") == kilometers) {
                recovered.toMobileTrip()
            } else throw failure
        }
        check(result.id == tripId && result.status == "IN_PROGRESS" && result.startKm == kilometers && result.plate == vehicle.plate) {
            "O servidor não confirmou os dados esperados. O rascunho foi preservado."
        }
        runCatching { TripRecoveryStore.saveTrips(context, session.username, listOf(result)) }
        return result
    }

    fun preview(photo: File): Bitmap {
        check(photo.isFile && photo.length() in 1..(10L * 1024 * 1024)) { "A foto não está disponível ou excede 10 MB." }
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.absolutePath, dimensions)
        check(dimensions.outWidth > 0 && dimensions.outHeight > 0) { "Não foi possível ler a foto. Fotografe novamente." }
        var sample = 1
        while (dimensions.outWidth / sample > 1024 || dimensions.outHeight / sample > 1024) sample *= 2
        return requireNotNull(BitmapFactory.decodeFile(photo.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })) {
            "Não foi possível abrir a prévia da foto."
        }
    }

    fun kilometers(value: Long): String = java.text.NumberFormat.getIntegerInstance(Locale.forLanguageTag("pt-BR")).format(value) + " km"
}
