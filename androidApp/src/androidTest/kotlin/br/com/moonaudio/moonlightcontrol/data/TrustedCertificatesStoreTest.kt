package br.com.moonaudio.moonlightcontrol.data

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TrustedCertificatesStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "trusted-test-${UUID.randomUUID()}.json")
    private val scopes = mutableListOf<CoroutineScope>()
    private val origin = "https://10.1.1.20:23232"
    private val a = "ab".repeat(32)
    private val b = "cd".repeat(32)

    private fun openStore(): TrustedCertificatesStore {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        val dataStore = DataStoreFactory.create(
            serializer = TrustedCertificatesSerializer,
            corruptionHandler = ReplaceFileCorruptionHandler { emptyMap() },
            scope = scope,
            produceFile = { file },
        )
        return TrustedCertificatesStore(dataStore)
    }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        file.delete()
    }

    @Test
    fun fileOfTheReleasedAppIsMigrated() = runBlocking {
        // What versions up to 0.2.0 wrote: one certificate per origin.
        file.writeText("""{"version":1,"certificates":{"$origin":"${a.uppercase()}"}}""")
        val store = openStore()
        assertEquals(mapOf(origin to listOf(a)), store.certificates.first())

        store.trust(origin, b) // venue 2, same address
        assertEquals(mapOf(origin to listOf(b, a)), store.certificates.first())
        assertTrue(file.readText().contains("\"version\":2"))

        scopes.forEach { it.cancel() }
        assertEquals(mapOf(origin to listOf(b, a)), openStore().certificates.first())
    }

    @Test
    fun corruptedFileForgetsEverything() = runBlocking {
        file.writeText("{broken")
        assertEquals(emptyMap<String, List<String>>(), openStore().certificates.first())
    }
}
