package network.columba.app.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DraftOperationsTest {
    @Test
    fun `only equal draft keys wait and a cancelled reader does not break ordering`() =
        runTest {
            val release = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()

            fun enqueue(
                name: String,
                owner: String = "owner",
                peer: String = "peer",
                thread: ByteArray = byteArrayOf(1),
            ) = launch(start = CoroutineStart.UNDISPATCHED) {
                DraftOperations.ordered(owner, peer, thread) {
                    if (name == "write") release.await()
                    events.add(name)
                }
            }

            enqueue("write")
            enqueue("cancelled").cancel()
            enqueue("restore")
            enqueue("identity", owner = "other")
            enqueue("chat", peer = "other")
            enqueue("thread", thread = byteArrayOf(2))
            val independent = listOf("identity", "chat", "thread")
            assertEquals(independent, events)
            release.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertEquals(independent + listOf("write", "restore"), events)
        }
}
