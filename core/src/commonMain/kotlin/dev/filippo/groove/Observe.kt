package dev.filippo.groove

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Callback for platforms that can't collect flows directly (Swift). */
interface StateObserver {
    fun onChange(value: Any?)
}

class Watch internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/** Delivers the current value and every change on the main thread until cancelled. */
fun observe(flow: StateFlow<*>, observer: StateObserver): Watch {
    val scope: CoroutineScope = MainScope()
    return Watch(scope.launch { flow.collect { observer.onChange(it) } })
}
