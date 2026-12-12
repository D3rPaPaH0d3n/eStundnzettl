package com.estundnzettl.app.data.sync

/** Same protocol for both transports. A broken or incomplete journal is never interpreted as an empty database. */
internal suspend fun exchangeEntries(ledger: EntrySyncLedger, remote: EntrySyncTransport) {
    val known = ledger.knownBatchIds()
    val remoteIds = remote.listIds()
    // Don't silently reseed an emptied/replaced remote or discard its tombstones.
    check(remoteIds.containsAll(known)) { "Missing remote sync history" }
    val incoming = LinkedHashMap<String, String>()
    var chars = 0L
    for (id in remoteIds - known) {
        val body = remote.read(id)
        chars += body.length
        require(chars <= 16L * 1024 * 1024) { "Sync history too large" }
        incoming[id] = body
    }
    ledger.integrate(incoming)
    // A real download of our exact immutable bytes after a lost response is a receipt.
    // integrate verified every digest; never infer delivery from a listing or a local replay.
    if (incoming.isNotEmpty()) ledger.acknowledge(incoming.keys)
    val pending = ledger.prepare() // preflight even legacy outbox bytes before the first publish
    // Keep the SAME remote namespace. A v1 preview sees this immutable, unknown envelope
    // and fails its whole pull before any projection/upload. Fence even an old, otherwise idle
    // history and publish BEFORE retrying any existing immutable v1 outbox payload.
    if (OVERLAP_FENCE_ID !in remoteIds) {
        remote.publish(OVERLAP_FENCE_ID, overlapFence)
        ledger.integrate(mapOf(OVERLAP_FENCE_ID to overlapFence))
    }
    for ((id, body) in pending) {
        remote.publish(id, body)
        ledger.acknowledge(setOf(id))
    }
}
