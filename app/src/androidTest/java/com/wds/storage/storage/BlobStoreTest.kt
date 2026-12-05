package com.wds.storage.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wds.storage.database.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Random
import java.util.UUID

/** Chạy trên thiết bị (Room thật, hệ tập tin thật): phân quyền, toàn vẹn, resume, thay thế bên ghi, ủy quyền. */
@RunWith(AndroidJUnit4::class)
class BlobStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var dir: File
    private lateinit var store: BlobStore
    private val owner = "o".repeat(64)
    private val other = "x".repeat(64)

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(ctx.cacheDir, "blobs-" + UUID.randomUUID()).also { it.mkdirs() }
        store = BlobStore(dir, db.blobDao()) { 1L shl 40 }
    }

    @After fun tearDown() { db.close(); dir.deleteRecursively() }

    private fun data(n: Int) = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun id() = UUID.randomUUID().toString()

    private suspend fun put(caller: String, id: String, d: ByteArray, offset: Long = 0, hash: String = sha(d)) {
        store.openWriter(caller, id, d.size.toLong(), offset, null).use { w ->
            w.write(d, offset.toInt(), d.size - offset.toInt())
            w.finish(hash)
        }
    }

    private suspend fun expectCode(code: String, block: suspend () -> Unit) {
        try { block(); fail("mong đợi BlobException($code)") } catch (e: BlobException) { assertEquals(code, e.code) }
    }

    @Test fun uploadThenDownloadRoundTrip() = runBlocking {
        val d = data(1_000_003); val b = id()
        put(owner, b, d)
        val st = store.stat(owner, b)
        assertTrue(st.complete); assertEquals(d.size.toLong(), st.length)
        store.openReader(owner, b, 0).use { r ->
            assertEquals(sha(d), r.sha256)
            assertEquals(d.size.toLong(), r.size)
            val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val k = r.read(buf); if (k < 0) break; md.update(buf, 0, k); total += k }
            assertEquals(d.size.toLong(), total)
            assertEquals(sha(d), md.digest().joinToString("") { "%02x".format(it) })
        }
        assertTrue(store.verify(owner, b))
    }

    @Test fun wrongHashRejectedAndDiscarded() = runBlocking {
        val d = data(5000); val b = id()
        expectCode("hash_mismatch") { put(owner, b, d, hash = "0".repeat(64)) }
        assertFalse(store.stat(owner, b).exists)
    }

    @Test fun pathTraversalIdsRejected() = runBlocking {
        for (bad in listOf("../../x", "..", "a/b", "", "x".repeat(300), "123e4567-e89b-12d3-a456-42661417400g")) {
            expectCode("bad_id") { store.stat(owner, bad) }
        }
    }

    @Test fun otherOwnerForbidden() = runBlocking {
        val d = data(2000); val b = id()
        put(owner, b, d)
        expectCode("forbidden") { store.stat(other, b) }
        expectCode("forbidden") { store.openReader(other, b, 0) }
        expectCode("forbidden") { store.delete(other, b) }
        expectCode("forbidden") { store.openWriter(other, b, d.size.toLong(), 0, null) }
    }

    @Test fun resumeFromPartialMatches() = runBlocking {
        val d = data(300_000); val b = id()
        store.openWriter(owner, b, d.size.toLong(), 0, null).use { it.write(d, 0, 123_456) } // rớt giữa chừng
        assertEquals(123_456L, store.stat(owner, b).length)
        put(owner, b, d, offset = 100_000) // thử lại từ offset nhỏ hơn: phần sau bị cắt rồi ghi lại
        assertTrue(store.stat(owner, b).complete)
        assertTrue(store.verify(owner, b))
    }

    @Test fun newWriterSupersedesOldWriter() = runBlocking {
        val d = data(400_000); val b = id()
        val w1 = store.openWriter(owner, b, d.size.toLong(), 0, null)
        w1.write(d, 0, 100_000)
        val w2 = store.openWriter(owner, b, d.size.toLong(), 0, null) // thử lại trong khi kết nối cũ còn treo
        try { w1.write(d, 100_000, 1000); fail("bên ghi cũ phải bị chặn") } catch (e: BlobException) { assertEquals("superseded", e.code) } catch (e: IOException) { /* raf đã đóng cũng chấp nhận */ }
        expectCode("superseded") { w1.finish(sha(d)) }
        w1.close()
        w2.write(d, 0, d.size)
        w2.finish(sha(d))
        w2.close()
        assertTrue(store.verify(owner, b))
    }

    @Test fun overflowAndIncompleteRejected() = runBlocking {
        val d = data(1000); val b = id()
        store.openWriter(owner, b, 1000, 0, null).use { w ->
            expectCode("overflow") { w.write(ByteArray(1001), 0, 1001) }
        }
        val b2 = id()
        store.openWriter(owner, b2, 1000, 0, null).use { w ->
            w.write(d, 0, 999)
            expectCode("incomplete") { w.finish(sha(d)) }
        }
    }

    @Test fun noSpaceReported() = runBlocking {
        val tiny = BlobStore(dir, db.blobDao()) { 100L }
        expectCode("no_space") { tiny.openWriter(owner, id(), 101, 0, null) }
    }

    @Test fun delegateCanWriteButNotReadOrDelete() = runBlocking {
        val d = data(50_000); val b = id()
        store.grant(owner, b, d.size.toLong(), sha(d), null, other)
        assertFalse(store.stat(other, b).complete)
        // bên được ủy quyền ghi đúng dữ liệu → chốt được
        put(other, b, d)
        assertTrue(store.stat(owner, b).complete)
        expectCode("forbidden") { store.openReader(other, b, 0) } // ủy quyền tự hết khi hoàn tất
        expectCode("forbidden") { store.delete(other, b) }
    }

    @Test fun delegateCannotCommitDifferentData() = runBlocking {
        val good = data(50_000); val evil = data(50_000).also { it[7] = (it[7] + 1).toByte() }; val b = id()
        store.grant(owner, b, good.size.toLong(), sha(good), null, other)
        expectCode("hash_mismatch") { put(other, b, evil) } // khai đúng hash của evil nhưng owner đã chốt hash mong đợi
        assertFalse(store.stat(owner, b).exists) // blob giả bị hủy, không để lại gì
    }

    @Test fun claimRequiresSecretAndMovesOwnership() = runBlocking {
        val secret = data(32); val b = id(); val d = data(3000)
        store.openWriter(owner, b, d.size.toLong(), 0, sha(secret)).use { it.write(d, 0, d.size); it.finish(sha(d)) }
        expectCode("forbidden") { store.claim(other, b, data(32)) }
        store.claim(other, b, secret)
        assertTrue(store.stat(other, b).complete)
        expectCode("forbidden") { store.stat(owner, b) }
    }

    @Test fun deepVerifyDetectsOnDiskCorruption() = runBlocking {
        val d = data(200_000); val b = id()
        put(owner, b, d)
        val f = File(dir, "$b.blob")
        java.io.RandomAccessFile(f, "rw").use { it.seek(777); it.write(0x55) }
        assertFalse(store.verify(owner, b))
    }
}
