package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ChunkerTest {
    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test
    fun `split and join round trip at every boundary`() {
        for (size in listOf(0, 1, 9, 10, 11, 19, 20, 21, 1000)) {
            val data = bytes(size)
            val chunks = Chunker.split(data, maxChunk = 10)
            assertContentEquals(data, Chunker.join(chunks), "size $size")
            assertTrue(chunks.all { it.size <= 10 }, "size $size")
        }
    }

    @Test
    fun `chunk count is the ceiling and empty data still yields one chunk`() {
        assertEquals(1, Chunker.split(ByteArray(0), 10).size)
        assertEquals(1, Chunker.split(bytes(10), 10).size)
        assertEquals(2, Chunker.split(bytes(11), 10).size)
        assertEquals(3, Chunker.split(bytes(Chunker.DEFAULT_MAX_CHUNK * 2 + 1)).size)
    }

    @Test
    fun `default chunk size leaves headroom under the Firestore document limit`() {
        assertTrue(Chunker.DEFAULT_MAX_CHUNK < 1_048_576 - 100_000)
    }

    @Test
    fun `non-positive chunk size is rejected`() {
        assertFailsWith<IllegalArgumentException> { Chunker.split(bytes(5), 0) }
    }

    @Test
    fun `sha256 matches known vectors`() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Chunker.sha256Hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Chunker.sha256Hex("abc".toByteArray()))
    }

    @Test
    fun `matches detects corruption and mixed revisions`() {
        val data = bytes(50)
        val meta = PayloadMetaTest.meta(size = data.size, sha256 = Chunker.sha256Hex(data))
        assertTrue(Chunker.matches(data, meta))

        val flipped = data.copyOf().also { it[10] = (it[10] + 1).toByte() }
        assertFalse(Chunker.matches(flipped, meta))
        assertFalse(Chunker.matches(data.copyOf(49), meta))
    }
}

class FingerprintTest {
    @Test
    fun `same content gives the same fingerprint regardless of part order`() {
        val a = Fingerprint.of(listOf("x" to byteArrayOf(1, 2), "y" to byteArrayOf(3)))
        val b = Fingerprint.of(listOf("y" to byteArrayOf(3), "x" to byteArrayOf(1, 2)))
        assertEquals(a, b)
        assertEquals(64, a.length)
    }

    @Test
    fun `any change in content or name changes the fingerprint`() {
        val base = Fingerprint.of(listOf("x" to byteArrayOf(1, 2)))
        assertNotEquals(base, Fingerprint.of(listOf("x" to byteArrayOf(1, 3))))
        assertNotEquals(base, Fingerprint.of(listOf("z" to byteArrayOf(1, 2))))
        assertNotEquals(base, Fingerprint.of(emptyList()))
    }

    @Test
    fun `field boundaries are unambiguous`() {
        val one = Fingerprint.of(listOf("a" to "bc".toByteArray(), "d" to ByteArray(0)))
        val two = Fingerprint.of(listOf("a" to "b".toByteArray(), "cd" to ByteArray(0)))
        assertNotEquals(one, two)
        val three = Fingerprint.of(listOf("a" to ByteArray(0), "b" to "c".toByteArray()))
        val four = Fingerprint.of(listOf("a" to "b".toByteArray(), "" to "c".toByteArray()))
        assertNotEquals(three, four)
    }
}
