package com.boox.agent.boox

import android.content.Context
import android.provider.Settings

/**
 * Frontlight control for Onyx Boox devices.
 *
 * The bundled Onyx SDK reflects into android.onyx.hardware.DeviceController, but on this
 * firmware every frontlight method is marked hidden-api BLOCKED, so the SDK's reflection is
 * silently rejected and returns false. We lift the hidden-api restriction once, then drive
 * DeviceController directly. If that is unavailable we fall back to the SDK.
 */
object FrontLight {

    private const val DC = "android.onyx.hardware.DeviceController"

    @Volatile private var unlocked = false
    @Volatile private var dcClass: Class<*>? = null
    @Volatile private var probed = false

    private val maxWarmCold = 120 // observed max duty for the warm/cold LEDs on this device
    private val INT = Int::class.javaPrimitiveType!!

    private fun ensureReady() {
        if (probed) return
        synchronized(this) {
            if (probed) return
            unlockHiddenApi()
            dcClass = runCatching { Class.forName(DC) }.getOrNull()
            probed = true
        }
    }

    private fun unlockHiddenApi() {
        if (unlocked) return
        runCatching {
            val cc = Class::class.java
            val classArrayClass = java.lang.reflect.Array.newInstance(Class::class.java, 0).javaClass
            val getDeclaredMethod = cc.getDeclaredMethod("getDeclaredMethod", String::class.java, classArrayClass)
            val forName = cc.getDeclaredMethod("forName", String::class.java)
            val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime")
            val getRuntime = getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null) as java.lang.reflect.Method
            val exempt = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf(Array<String>::class.java),
            ) as java.lang.reflect.Method
            val vmRuntime = getRuntime.invoke(null)
            exempt.invoke(vmRuntime, arrayOf("L"))
        }
        unlocked = true
    }

    private val classArrayClass by lazy { java.lang.reflect.Array.newInstance(Class::class.java, 0).javaClass }
    private val bridge by lazy {
        runCatching {
            Class::class.java.getDeclaredMethod("getDeclaredMethod", String::class.java, classArrayClass)
        }.getOrNull()
    }

    private fun methodOf(name: String, types: Array<Class<*>>): java.lang.reflect.Method? {
        val c = dcClass ?: return null
        (bridge?.let { runCatching { it.invoke(c, name, types) as java.lang.reflect.Method }.getOrNull() }
            ?: runCatching { c.getMethod(name, *types) }.getOrNull())
            ?.let { runCatching { it.isAccessible = true }; return it }
        return null
    }

    private fun call(name: String, vararg args: Pair<Class<*>, Any?>): Any? {
        val m = methodOf(name, Array(args.size) { args[it].first }) ?: return null
        val values = Array<Any?>(args.size) { args[it].second }
        return runCatching { m.invoke(null, *values) }.getOrNull()
    }

    val available: Boolean get() { ensureReady(); return dcClass != null }

    fun isOn(ctx: Context): Boolean? =
        (call("isBrightnessOn", Context::class.java to ctx) as? Boolean)
            ?: (call("getLightState", Context::class.java to ctx) as? Boolean)

    fun getBrightness(ctx: Context): Int? = call("getFrontLightValue", Context::class.java to ctx) as? Int

    fun hasCTM(ctx: Context): Boolean? = call("hasCTMBrightness", Context::class.java to ctx) as? Boolean

    fun turnOn(ctx: Context): Boolean? = call("openFrontLight", Context::class.java to ctx) as? Boolean

    fun turnOff(ctx: Context): Boolean? = call("closeFrontLight", Context::class.java to ctx) as? Boolean

    fun setFrontLightValue(ctx: Context, value: Int): Unit? {
        call("setFrontLightValue", Context::class.java to ctx, INT to value)
        return null
    }

    fun setWarmValue(ctx: Context, value: Int) {
        call("setWarmLightDeviceValue", Context::class.java to ctx, INT to value)
    }

    fun setColdValue(ctx: Context, value: Int) {
        call("setColdLightDeviceValue", Context::class.java to ctx, INT to value)
    }

    // Warm/cold LED levels the firmware currently reports (authoritative device scale).
    fun currentWarm(ctx: Context): Int = Settings.System.getInt(ctx.contentResolver, "screen_warm_brightness", -1)
    fun currentCold(ctx: Context): Int = Settings.System.getInt(ctx.contentResolver, "screen_cold_brightness", -1)
}
