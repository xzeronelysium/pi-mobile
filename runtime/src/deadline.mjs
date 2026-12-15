// A wall-clock ceiling for one asynchronous step, on every runtime this app ships to.
//
// `AbortSignal.timeout` and `AbortSignal.any` are missing on older WebViews, so a request deadline
// cannot be built on them. This returns one signal that fires for the caller's own reason or for
// the ceiling, plus the promise that tells the two apart. The signal is advisory: a transport that
// ignores it keeps running, so a caller that must answer on time stops waiting on `expired` too.
// `dispose` detaches both sources once the step is over.

export function deadlineSignal(timeoutMs, signal) {
  const controller = new AbortController();
  let cause = 'timeout';
  const abort = () => {
    cause = 'aborted';
    controller.abort(signal?.reason);
  };
  if (signal?.aborted) abort();
  else signal?.addEventListener('abort', abort, { once: true });
  /** Resolves with `'aborted'` when the caller's signal fired, or `'timeout'` at the ceiling. */
  const expired = new Promise(resolve => {
    const settle = () => resolve(cause);
    if (controller.signal.aborted) settle();
    else controller.signal.addEventListener('abort', settle, { once: true });
  });
  const timer = setTimeout(() => controller.abort(new Error(`Deadline of ${timeoutMs}ms exceeded`)), timeoutMs);
  return {
    signal: controller.signal,
    expired,
    dispose() {
      clearTimeout(timer);
      signal?.removeEventListener('abort', abort);
    },
  };
}
