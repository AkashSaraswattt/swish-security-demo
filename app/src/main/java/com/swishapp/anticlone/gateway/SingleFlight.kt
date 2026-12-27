package com.swishapp.anticlone.gateway

import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * Collapses concurrent callers onto one in-flight execution: while [run] is executing its block, other callers wait for
 * and share that result instead of starting another. Used so overlapping startup checks (double launch, recreate, a guard
 * redirect racing the gateway) cannot send duplicate register/verify requests.
 */
class SingleFlight<T> {
    private val lock = Any()
    private var inFlight: FutureTask<T>? = null

    fun run(block: () -> T): T {
        val task: FutureTask<T>; val owner: Boolean
        synchronized(lock) {
            val cur = inFlight
            if (cur != null) { task = cur; owner = false } else { task = FutureTask(block); inFlight = task; owner = true }
        }
        if (owner) try { task.run() } finally { synchronized(lock) { inFlight = null } }
        try { return task.get() } catch (e: ExecutionException) { throw e.cause ?: e }
    }
}
