// From Mihon (Apache License 2.0, see assets/licenses/mihon.txt), changed for DropSauce.
package tachiyomi.core.common.util.lang

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import rx.Observable
import rx.Subscriber
import rx.Subscription

suspend fun <T> Observable<T>.awaitSingle(): T = single().awaitOne()

@OptIn(InternalCoroutinesApi::class)
private suspend fun <T> Observable<T>.awaitOne(): T = suspendCancellableCoroutine { cont ->
	cont.unsubscribeOnCancellation(
		subscribe(
			object : Subscriber<T>() {
				override fun onStart() {
					request(1)
				}

				override fun onNext(t: T) {
					cont.resume(t)
				}

				override fun onCompleted() {
					if (cont.isActive) {
						cont.resumeWithException(IllegalStateException("Should have invoked onNext"))
					}
				}

				override fun onError(e: Throwable) {
					// Match Mihon's atomic resume: RxJava 1 may race a cancellation with its
					// NoSuchElementException, and a plain isActive check is not race-safe.
					val token = cont.tryResumeWithException(e)
					if (token != null) {
						cont.completeResume(token)
					}
				}
			},
		),
	)
}

private fun <T> CancellableContinuation<T>.unsubscribeOnCancellation(sub: Subscription) =
	invokeOnCancellation { sub.unsubscribe() }
