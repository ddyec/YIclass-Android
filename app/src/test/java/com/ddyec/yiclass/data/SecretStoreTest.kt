package com.ddyec.yiclass.data

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecretStoreTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("secrets", 0).edit().clear().commit()
        SecretStore.setKeyLoaderForTest(null)
    }

    @After
    fun tearDown() {
        SecretStore.setKeyLoaderForTest(null)
    }

    private fun generateAesKey(): SecretKey {
        val kg = KeyGenerator.getInstance("AES")
        kg.init(256)
        return kg.generateKey()
    }

    @Test
    fun cachesSecretKeyAcrossRepeatedSaveAndReadCallsAndInstances() {
        val key = generateAesKey()
        val loads = AtomicInteger(0)
        SecretStore.setKeyLoaderForTest {
            loads.incrementAndGet()
            key
        }

        val first = SecretStore(context)
        first.save("sk-secret-1")
        assertEquals("sk-secret-1", first.read())

        val second = SecretStore(context)
        assertEquals("sk-secret-1", second.read())
        second.save("sk-secret-2")
        assertEquals("sk-secret-2", first.read())

        assertEquals("KeyStore loader should be invoked once per process lifetime", 1, loads.get())
    }

    @Test
    fun cachesSecretKeyThreadSafelyUnderConcurrentAccess() {
        val key = generateAesKey()
        val loads = AtomicInteger(0)
        SecretStore.setKeyLoaderForTest {
            Thread.sleep(25)
            loads.incrementAndGet()
            key
        }

        val pool = Executors.newFixedThreadPool(4)
        try {
            SecretStore(context).save("sk-concurrent")
            SecretStore.resetCacheForTest()
            loads.set(0)

            val tasks = List(4) { Callable { SecretStore(context).read() } }
            val results = pool.invokeAll(tasks).map { it.get() }
            results.forEach { assertEquals("sk-concurrent", it) }
            assertEquals("Concurrent reads should load the key exactly once", 1, loads.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun reloadsKeyOnceWhenCachedKeyHandleIsInvalidated() {
        val invalidKey = object : SecretKey {
            override fun getAlgorithm(): String = "INVALID_ALG"
            override fun getFormat(): String = "RAW"
            override fun getEncoded(): ByteArray = ByteArray(3) // invalid AES key length -> InvalidKeyException
        }
        val validKey = generateAesKey()
        val loads = AtomicInteger(0)
        SecretStore.setKeyLoaderForTest {
            if (loads.incrementAndGet() == 1) invalidKey else validKey
        }

        val store = SecretStore(context)
        store.save("sk-recovered")
        assertEquals("sk-recovered", store.read())
        assertEquals(
            "Invalidated cached key should trigger exactly one reload",
            2,
            loads.get()
        )
    }
}
