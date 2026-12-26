package app.companion

import app.companion.proto.B64
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import android.content.SharedPreferences
import java.util.concurrent.atomic.AtomicInteger

/** Minimal in-memory SharedPreferences (only what PairingStore uses). */
internal fun fakePrefs(): SharedPreferences {
    val m = HashMap<String, Any?>()
    fun editor(): SharedPreferences.Editor {
        val pending = HashMap<String, Any?>(); val removed = HashSet<String>()
        lateinit var ed: SharedPreferences.Editor
        ed = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, meth, a ->
            when (meth.name) {
                "putString", "putBoolean" -> { pending[a[0] as String] = a[1]; ed }
                "remove" -> { removed += a[0] as String; ed }
                "apply", "commit" -> { removed.forEach(m::remove); m.putAll(pending); true }
                else -> ed
            }
        } as SharedPreferences.Editor
        return ed
    }
    return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, meth, a ->
        when (meth.name) {
            "getString" -> m[a[0] as String] as String? ?: a[1]
            "getBoolean" -> m[a[0] as String] as Boolean? ?: a[1]
            "edit" -> editor()
            else -> null
        }
    } as SharedPreferences
}

class ForgetTest {
    @Test fun clearRemovesPairingKeepsUiPrefs() {
        val st = PairingStore(fakePrefs())
        st.disabledPages = setOf("living")
        st.save(Pairing("PC", "AA:BB:CC:DD:EE:FF", ByteArray(32) { 1 }))
        assertNotNull(st.load())
        st.clear()
        assertNull(st.load())
        assertEquals(setOf("living"), st.disabledPages)
    }

    /** The old guard (`if job.isActive return`) dropped the relaunch while the cancelled loop was still unwinding. */
    @Test fun restartRelaunchesWhileOldJobUnwinds() = runBlocking {
        val starts = AtomicInteger()
        val r = RestartableJob(CoroutineScope(Dispatchers.Default)) { starts.incrementAndGet(); withContext(NonCancellable) { delay(200) } }
        r.startIfIdle(); delay(50)
        r.restart(); delay(50)
        assertEquals(2, starts.get())
        r.startIfIdle() // still active: no extra launch
        delay(50); assertEquals(2, starts.get())
    }
}
