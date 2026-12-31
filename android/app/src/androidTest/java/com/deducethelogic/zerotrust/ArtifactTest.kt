package com.deducethelogic.zerotrust
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
@RunWith(AndroidJUnit4::class)
class ArtifactTest {
    @Test fun missingManifestFailsClosed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val missing = File(context.cacheDir, "nonexistent-" + java.util.UUID.randomUUID())
        assertTrue(runCatching { ModelBundle.load(missing) }.isFailure)
    }
    @Test fun offlineAppHasNoInternetPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(android.Manifest.permission.INTERNET))
    }
}
