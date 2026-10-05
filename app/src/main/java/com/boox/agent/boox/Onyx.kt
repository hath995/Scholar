package com.boox.agent.boox

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.View
import com.onyx.android.sdk.api.device.FrontLightController
import com.onyx.android.sdk.api.device.epd.EpdController
import com.onyx.android.sdk.api.device.epd.UpdateMode
import java.lang.ref.WeakReference

/**
 * Thin wrapper over the Onyx SDK. Every call is guarded so a missing or
 * firmware-specific API degrades to a clear error string instead of crashing.
 */
object Onyx {

    // The currently displayed root view, set by the UI, used to drive EPD refresh.
    private var rootViewRef: WeakReference<View>? = null

    fun attachRootView(view: View) {
        rootViewRef = WeakReference(view)
    }

    // ---- Frontlight ----

    fun getFrontLight(ctx: Context): String = guard {
        if (FrontLight.available) {
            val on = FrontLight.isOn(ctx)
            val brightness = FrontLight.getBrightness(ctx)
            val warm = FrontLight.currentWarm(ctx)
            val cold = FrontLight.currentCold(ctx)
            "frontLight: on=$on brightness=$brightness warm=$warm cold=$cold ctm=${FrontLight.hasCTM(ctx)}"
        } else {
            val bMax = runCatching { FrontLightController.getBrightnessMaximum(ctx) }.getOrDefault(100)
            val brightness = runCatching { FrontLightController.getBrightness(ctx) }.getOrDefault(-1)
            val warm = runCatching { FrontLightController.getWarmLightConfigValue(ctx) }.getOrDefault(-1)
            val on = runCatching { FrontLightController.isLightOn(ctx) }.getOrDefault(false)
            "frontLight: on=$on brightness=$brightness/$bMax warm=$warm"
        }
    }

    fun setBrightness(ctx: Context, value: Int): String = guard {
        if (FrontLight.available) {
            applyCtm(ctx, value, deriveWarmth(ctx))
        } else {
            "setBrightness($value) -> ${FrontLightController.setBrightness(ctx, value)}"
        }
    }

    fun setWarmth(ctx: Context, value: Int): String = guard {
        if (FrontLight.available) {
            applyCtm(ctx, deriveBrightness(ctx), value)
        } else {
            "setWarmth($value) -> ${FrontLightController.setWarmLightDeviceValue(ctx, value)}"
        }
    }

    fun setFrontLightOn(ctx: Context, on: Boolean): String = guard {
        if (FrontLight.available) {
            if (on) {
                applyCtm(ctx, deriveBrightness(ctx).coerceAtLeast(1), deriveWarmth(ctx))
                "turnOn -> ${FrontLight.turnOn(ctx)}"
            } else {
                "turnOff -> ${FrontLight.turnOff(ctx)}"
            }
        } else {
            "turn${if (on) "On" else "Off"}() -> ${if (on) FrontLightController.turnOn(ctx) else FrontLightController.turnOff(ctx)}"
        }
    }

    // brightness 0-100, warmth 0-100 (100 = warmest). Maps to warm/cold LED duty.
    private fun applyCtm(ctx: Context, brightness: Int, warmth: Int): String {
        val b = brightness.coerceIn(0, 100)
        val w = warmth.coerceIn(0, 100)
        val warm = (b / 100.0 * w / 100.0 * 120).toInt()
        val cold = (b / 100.0 * (100 - w) / 100.0 * 120).toInt()
        if (b > 0) FrontLight.turnOn(ctx) else FrontLight.turnOff(ctx)
        FrontLight.setWarmValue(ctx, warm)
        FrontLight.setColdValue(ctx, cold)
        return "applied brightness=$b warmth=$w -> warm=$warm cold=$cold"
    }

    private fun deriveWarmth(ctx: Context): Int {
        val warm = FrontLight.currentWarm(ctx).coerceAtLeast(0)
        val cold = FrontLight.currentCold(ctx).coerceAtLeast(0)
        val sum = warm + cold
        return if (sum <= 0) 50 else (warm * 100 / sum)
    }

    private fun deriveBrightness(ctx: Context): Int {
        val warm = FrontLight.currentWarm(ctx).coerceAtLeast(0)
        val cold = FrontLight.currentCold(ctx).coerceAtLeast(0)
        return ((warm + cold) * 100 / 120).coerceIn(0, 100)
    }

    // ---- EPD refresh ----

    fun refresh(full: Boolean): String = guard {
        val view = rootViewRef?.get() ?: return@guard "no active view to refresh"
        val mode = if (full) UpdateMode.GC else UpdateMode.DU
        EpdController.invalidate(view, mode)
        "refresh(${if (full) "GC full" else "DU partial"}) requested"
    }

    // ---- Device info ----

    fun deviceInfo(ctx: Context): String = guard {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalGb = stat.totalBytes / 1024.0 / 1024.0 / 1024.0
        val freeGb = stat.availableBytes / 1024.0 / 1024.0 / 1024.0
        buildString {
            append("model=${Build.MANUFACTURER} ${Build.MODEL}; ")
            append("android=${Build.VERSION.RELEASE} (api ${Build.VERSION.SDK_INT}); ")
            append("board=${Build.BOARD}; ")
            append("battery=$battery%%; ")
            append("storage=${"%.1f".format(freeGb)}/${"%.1f".format(totalGb)} GB free/total; ")
            append("ram=${"%.1f".format(mem.availMem / 1e9)}/${"%.1f".format(mem.totalMem / 1e9)} GB avail/total")
        }
    }

    private inline fun guard(block: () -> String): String = try {
        block()
    } catch (t: Throwable) {
        "unavailable: ${t.javaClass.simpleName}: ${t.message}"
    }
}
