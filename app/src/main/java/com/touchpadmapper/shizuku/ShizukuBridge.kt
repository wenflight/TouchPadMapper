package com.touchpadmapper.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.touchpadmapper.BuildConfig
import rikka.shizuku.Shizuku

/**
 * Manages binding and lifecycle of the Shizuku UserService (ITouchInjector).
 */
object ShizukuBridge {

    @Volatile
    var injector: ITouchInjector? = null
        private set

    private var bound = false
    private val listeners = mutableSetOf<(Boolean) -> Unit>()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            injector = ITouchInjector.Stub.asInterface(service)
            bound = injector != null
            notifyListeners()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            injector = null
            bound = false
            notifyListeners()
        }
    }

    fun isShizukuReady(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun addConnectionListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
        listener(injector != null)
    }

    fun removeConnectionListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun bind(context: Context) {
        if (!isShizukuReady() || bound) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, TouchInjectorService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("touch_injector")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        try {
            Shizuku.bindUserService(args, connection)
        } catch (_: Throwable) {
            bound = false
        }
    }

    fun unbind(context: Context) {
        if (!bound) return
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, TouchInjectorService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("touch_injector")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        try {
            injector?.stopCapture()
            Shizuku.unbindUserService(args, connection, true)
        } catch (_: Throwable) {
        } finally {
            injector = null
            bound = false
            notifyListeners()
        }
    }

    private fun notifyListeners() {
        val connected = injector != null
        listeners.toList().forEach { it(connected) }
    }
}
