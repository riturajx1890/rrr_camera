package com.rrrcamera.app.data.datasource

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.Executors

// A fix older than this is from somewhere else; leave the photo untagged.
private const val MAX_AGE_MS = 10 * 60 * 1000L

/**
 * Where the photo was taken, for "Save location" (image-quality plan Q3.3).
 * Platform LocationManager only — no Play services dependency. [current]
 * never blocks the shutter: it returns the newest recent fix the phone
 * already has, and [refresh] asks for a fresh one in the background (the
 * camera repository calls it when the setting is on and the camera opens).
 */
class LocationSource(context: Context) {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var fresh: Location? = null

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The newest fix under [MAX_AGE_MS] old, or null (no permission, location off, nothing recent). */
    @SuppressLint("MissingPermission") // checked by hasPermission()
    fun current(): Location? {
        if (!hasPermission()) return null
        val known = runCatching {
            manager.getProviders(true).mapNotNull { provider -> manager.getLastKnownLocation(provider) }
        }.getOrDefault(emptyList())
        return (known + listOfNotNull(fresh))
            .filter { System.currentTimeMillis() - it.time <= MAX_AGE_MS }
            .maxByOrNull { it.time }
    }

    /** Asks for one fresh fix without waiting for it (API 30+; older phones rely on last-known fixes). */
    @SuppressLint("MissingPermission") // checked by hasPermission()
    fun refresh() {
        if (!hasPermission() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) } ?: return
        runCatching {
            manager.getCurrentLocation(provider, CancellationSignal(), executor) { location -> if (location != null) fresh = location }
        }
    }
}
