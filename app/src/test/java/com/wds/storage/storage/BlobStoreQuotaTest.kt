package com.wds.storage.storage

import com.wds.storage.database.BlobDao
import com.wds.storage.database.OwnerUsage
import com.wds.storage.database.StoredBlobEntity
import com.wds.storage.security.Crypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

private class FakeBlobDao : BlobDao {
    val rows = HashMap<String, StoredBlobEntity>()
    override suspend fun get(id: String) = rows[id]
    override suspend fun upsert(blob: StoredBlobEntity) { rows[blob.blobId] = blob }
    override suspend fun delete(id: String) { rows.remove(id) }
    override suspend fun totalReserved() = rows.values.sumOf { it.size }
    override suspend fun reservedBy(fp: String) = rows.values.filter { it.ownerFingerprint == fp }.sumOf { it.size }
    override suspend fun incomplete() = rows.values.filter { !it.complete }
    override fun observeOwnerUsage(): Flow<List<OwnerUsage>> = flowOf(emptyList())
    override suspend fun byOwner(fp: String) = rows.values.filter { it.ownerFingerprint == fp }
    override suspend fun reassignOwner(from: String, to: String) = Unit
    override suspend fun reassignDelegate(from: String, to: String) = Unit
}

class BlobStoreQuotaTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dao = FakeBlobDao()
    private fun store(limit: Long = 0, free: Long = 1_000) =
        BlobStore(tmp.root, dao, { free }, { if (it == "self") 0L else limit })

    private fun id() = UUID.randomUUID().toString()

    private fun code(block: suspend () -> Unit): String? = runBlocking {
        try { block(); null } catch (e: BlobException) { e.code }
    }

    private suspend fun put(s: BlobStore, owner: String, id: String, data: ByteArray) {
        s.openWriter(owner, id, data.size.toLong(), 0, null).use {
            it.write(data, 0, data.size)
            it.finish(Crypto.sha256Hex(data))
        }
    }

    @Test fun peerCannotExceedItsLimit() = runBlocking {
        val s = store(limit = 10)
        put(s, "a", id(), ByteArray(6))
        assertEquals("peer_quota", code { s.openWriter("a", id(), 5, 0, null) })
        assertEquals("peer_quota", code { s.grant("a", id(), 5, "", null, "d") })
        put(s, "a", id(), ByteArray(4))
        put(s, "b", id(), ByteArray(10)) // hạn mức tính riêng từng máy
        put(s, "self", id(), ByteArray(50))
    }

    @Test fun deletingFreesQuota() = runBlocking {
        val s = store(limit = 10)
        val first = id()
        put(s, "a", first, ByteArray(10))
        s.delete("a", first)
        put(s, "a", id(), ByteArray(10))
    }

    @Test fun globalFreeSpaceStillApplies() {
        assertEquals("no_space", code { store(free = 3).openWriter("a", id(), 4, 0, null) })
    }

    @Test fun roundTripAndOwnerOnlyAccess() = runBlocking {
        val s = store()
        val blob = id()
        val data = byteArrayOf(1, 2, 3, 4)
        put(s, "a", blob, data)
        val out = ByteArray(4)
        s.openReader("a", blob, 0).use { assertEquals(4, it.read(out)) }
        assertArrayEquals(data, out)
        assertTrue(s.verify("a", blob))
        assertEquals("forbidden", code { s.openReader("b", blob, 0) })
        assertEquals("forbidden", code { s.delete("b", blob) })
    }

    @Test fun wrongHashDiscardsBlob() {
        val blob = id()
        assertEquals("hash_mismatch", code {
            store().openWriter("a", blob, 2, 0, null).use {
                it.write(ByteArray(2), 0, 2)
                it.finish("00")
            }
        })
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun rejectsPathLikeIds() {
        assertEquals("bad_id", code { store().openWriter("a", "../x", 1, 0, null) })
    }
}
