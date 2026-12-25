package com.touchpadmapper.shizuku

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.lang.reflect.Method

class MultiTouchEngine {

    private data class ActivePointer(
        val slotKey: String,
        val pointerId: Int,
        var x: Float,
        var y: Float
    )

    private val lock = Any()
    private val activePointers = mutableListOf<ActivePointer>()
    private val usedIds = BooleanArray(MAX_POINTERS)
    private var downTime: Long = 0L
    private var lastEventTime: Long = 0L

    @Volatile
    var lastInjectStatus: String = "OK"
        private set

    @Volatile
    var targetDisplayId: Int = 0
        private set

    private var injectorInstance: Any? = null
    private var injectMethod: Method? = null
    private var setDisplayIdMethod: Method? = null

    init {
        initInjector()
    }

    @SuppressLint("PrivateApi")
    private fun initInjector() {
        try {
            setDisplayIdMethod = InputEvent::class.java.getMethod(
                "setDisplayId",
                Int::class.javaPrimitiveType
            )
            Log.i(TAG, "Bound InputEvent.setDisplayId(int)")
        } catch (t: Throwable) {
            Log.w(TAG, "InputEvent.setDisplayId unavailable: ${t.message}")
        }

        val candidateClasses = listOf(
            "android.hardware.input.InputManagerGlobal",
            "android.hardware.input.InputManager"
        )
        for (className in candidateClasses) {
            try {
                val clazz = Class.forName(className)
                val getInstance = clazz.getMethod("getInstance")
                val instance = getInstance.invoke(null)
                if (instance != null) {
                    val method = clazz.getMethod(
                        "injectInputEvent",
                        InputEvent::class.java,
                        Int::class.javaPrimitiveType
                    )
                    injectorInstance = instance
                    injectMethod = method
                    Log.i(TAG, "Bound touch injector via $className")
                    return
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Injector candidate $className unavailable: ${t.message}")
            }
        }
        Log.e(TAG, "Failed to bind InputManager injectInputEvent")
    }

    fun setDisplayId(displayId: Int) {
        val normalized = displayId.coerceAtLeast(0)
        synchronized(lock) {
            if (targetDisplayId != normalized) {
                releaseAllLocked()
                targetDisplayId = normalized
                Log.i(TAG, "Target displayId switched to $normalized")
            }
        }
    }

    private fun allocatePointerId(): Int {
        for (i in 0 until MAX_POINTERS) {
            if (!usedIds[i]) {
                usedIds[i] = true
                return i
            }
        }
        return -1
    }

    private fun releasePointerId(id: Int) {
        if (id in 0 until MAX_POINTERS) {
            usedIds[id] = false
        }
    }

    fun pointerDown(slotKey: String, x: Float, y: Float) {
        synchronized(lock) {
            val existing = activePointers.firstOrNull { it.slotKey == slotKey }
            if (existing != null) {
                existing.x = x
                existing.y = y
                dispatchLocked(MotionEvent.ACTION_MOVE)
                return
            }

            val id = allocatePointerId()
            if (id < 0) return

            val now = SystemClock.uptimeMillis()
            if (activePointers.isEmpty()) {
                downTime = now
            }
            activePointers.add(ActivePointer(slotKey, id, x, y))
            val index = activePointers.lastIndex
            val action = if (activePointers.size == 1) {
                MotionEvent.ACTION_DOWN
            } else {
                MotionEvent.ACTION_POINTER_DOWN or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            }
            dispatchLocked(action, now)
        }
    }

    fun pointerMove(slotKey: String, x: Float, y: Float) {
        synchronized(lock) {
            val pointer = activePointers.firstOrNull { it.slotKey == slotKey } ?: return
            if (pointer.x == x && pointer.y == y) return
            pointer.x = x
            pointer.y = y
            dispatchLocked(MotionEvent.ACTION_MOVE)
        }
    }

    fun pointerUp(slotKey: String) {
        synchronized(lock) {
            pointerUpLocked(slotKey)
        }
    }

    private fun pointerUpLocked(slotKey: String) {
        val index = activePointers.indexOfFirst { it.slotKey == slotKey }
        if (index < 0) return

        val pointer = activePointers[index]
        val action = if (activePointers.size == 1) {
            MotionEvent.ACTION_UP
        } else {
            MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        }
        dispatchLocked(action)

        activePointers.removeAt(index)
        releasePointerId(pointer.pointerId)
    }

    fun releaseAll() {
        synchronized(lock) {
            releaseAllLocked()
        }
    }

    private fun releaseAllLocked() {
        while (activePointers.isNotEmpty()) {
            val lastKey = activePointers.last().slotKey
            pointerUpLocked(lastKey)
        }
    }

    fun isPointerActive(slotKey: String): Boolean {
        synchronized(lock) {
            return activePointers.any { it.slotKey == slotKey }
        }
    }

    private fun dispatchLocked(action: Int, eventTime: Long = SystemClock.uptimeMillis()) {
        val instance = injectorInstance ?: return
        val method = injectMethod ?: return
        val count = activePointers.size
        if (count == 0) return

        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply {
                id = activePointers[i].pointerId
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().apply {
                x = activePointers[i].x
                y = activePointers[i].y
                pressure = 1.0f
                size = 1.0f
                touchMajor = 16f
                touchMinor = 16f
                toolMajor = 16f
                toolMinor = 16f
            }
        }

        val safeTime = maxOf(eventTime, downTime, lastEventTime)
        lastEventTime = safeTime

        val event = MotionEvent.obtain(
            downTime,
            safeTime,
            action,
            count,
            props,
            coords,
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0
        )
        try {
            val dispId = targetDisplayId
            if (dispId >= 0) {
                setDisplayIdMethod?.invoke(event, dispId)
            }
            val result = method.invoke(instance, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            if (result is Boolean && !result) {
                Log.w(TAG, "injectInputEvent returned false (displayId=$dispId)")
                lastInjectStatus = "injectInputEvent returned false (displayId=$dispId)"
            } else {
                lastInjectStatus = "OK (displayId=$dispId)"
            }
        } catch (t: Throwable) {
            Log.e(TAG, "injectInputEvent(displayId=$targetDisplayId) failed: ${t.message}")
            lastInjectStatus = "Error: ${t.message}"
        } finally {
            event.recycle()
        }
    }

    companion object {
        private const val TAG = "MultiTouchEngine"
        private const val MAX_POINTERS = 10
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
    }
}
