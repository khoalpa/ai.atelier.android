package com.aiatelier.android

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

internal data class AiJob(
    val id: String,
    val owner: String,
    val status: String,
    val error: String?,
    val cancel: Boolean,
    val stage: String?,
) {
    val terminal: Boolean get() = status in setOf("completed", "cancelled", "failed")
}

internal class AiJobs(private val context: Context) {
    private val database = Database(context)
    private val vault = PeerVault(context)
    private val root = File(context.filesDir, "ai-jobs")
    private val studio = StudioStore(context)

    fun peer(): Peer? = vault.load()
    fun pair(invite: String) {
        val (endpoint, code) = Peer.invite(invite)
        val peer = MobileClient(endpoint).pair(code)
        vault.save(peer)
    }

    fun disconnect() {
        val current = peer() ?: return
        try {
            MobileClient(current).json("/v1/session", "DELETE")
        } catch (error: MobileHttpError) {
            if (error.status != 401) throw error
        }
        vault.clear()
    }

    fun forget() = vault.clear()

    fun capabilities(): JSONObject = MobileClient(peer() ?: throw IOException("Not paired")).json("/v1/capabilities")

    fun submit(draft: Draft) {
        val current = peer() ?: throw IOException("Not paired")
        val id = UUID.randomUUID().toString().replace("-", "")
        val dir = folder(id)
        try {
            studio.prepareAi(draft, File(dir, "input.png"))
            val values = ContentValues().apply {
                put("id", id)
                put("owner", owner(current))
                put("status", "sending")
            }
            database.writableDatabase.insertOrThrow("jobs", null, values)
        } catch (error: Exception) {
            File(dir, "input.png").delete()
            dir.delete()
            throw error
        }
        schedule(id)
    }

    fun list(): List<AiJob> {
        val current = peer() ?: return emptyList()
        return database.readableDatabase.query("jobs", null, "owner=?", arrayOf(owner(current)), null, null, "rowid DESC")
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(AiJob(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                        owner = cursor.getString(cursor.getColumnIndexOrThrow("owner")),
                        status = cursor.getString(cursor.getColumnIndexOrThrow("status")),
                        error = cursor.getString(cursor.getColumnIndexOrThrow("error")),
                        cancel = cursor.getInt(cursor.getColumnIndexOrThrow("cancel")) != 0,
                        stage = cursor.getString(cursor.getColumnIndexOrThrow("stage")),
                    ))
                }
            }
    }

    fun cancel(id: String) {
        if (list().none { it.id == id && !it.terminal }) return
        update(id, ContentValues().apply { put("cancel", 1) })
        schedule(id)
    }

    fun resume() = list().filterNot { it.terminal }.forEach { schedule(it.id) }

    fun sync(id: String): Boolean = synchronized(SYNC) {
        val peer = peer() ?: return true
        val job = list().firstOrNull { it.id == id } ?: return true
        if (job.terminal) return true
        val http = MobileClient(peer)
        val file = File(folder(id), "input.png")
        val response = try {
            if (job.cancel) {
                http.json("/v1/jobs/$id/cancel", "POST")
            } else if (job.status == "sending") {
                http.submit(id, file)
            } else {
                http.json("/v1/jobs/$id")
            }
        } catch (error: MobileHttpError) {
            if (job.cancel && error.status == 404 && job.status == "sending") {
                finishFrom(id, JSONObject().put("status", "cancelled"))
                file.delete()
                return true
            }
            if (error.status in listOf(400, 404, 409, 413, 415)) {
                finishFrom(id, JSONObject().put("status", "failed").put("error", error.code))
                file.delete()
                return true
            }
            throw error
        }
        val finished = finishFrom(id, response)
        if (response.optString("status") != "sending") file.delete()
        finished
    }

    fun fetch(job: AiJob): Pair<File, File> {
        val peer = peer() ?: throw IOException("Not paired")
        require(job.owner == owner(peer) && job.status == "completed")
        val dir = folder(job.id)
        val comparison = File(dir, "comparison.png")
        val result = File(dir, "result.png")
        if (!comparison.isFile) MobileClient(peer).download(job.id, "comparison", comparison)
        if (!result.isFile) MobileClient(peer).download(job.id, "result", result)
        return comparison to result
    }

    private fun finishFrom(id: String, response: JSONObject): Boolean {
        val status = response.getString("status")
        check(status in listOf("queued", "running", "cancelling", "completed", "cancelled", "failed"))
        update(id, ContentValues().apply {
            put("status", status)
            put("stage", response.optString("stage").takeIf { !response.isNull("stage") })
            put("error", response.optString("error").takeIf { !response.isNull("error") })
        })
        return status in listOf("completed", "cancelled", "failed")
    }

    private fun update(id: String, values: ContentValues) {
        database.writableDatabase.update("jobs", values, "id=?", arrayOf(id))
    }

    private fun owner(peer: Peer): String = MessageDigest.getInstance("SHA-256").digest(peer.token.encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun folder(id: String): File = File(root, id).apply { mkdirs() }

    private fun schedule(id: String) {
        val request = OneTimeWorkRequestBuilder<AiSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("id" to id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("atelier-ai-$id", ExistingWorkPolicy.KEEP, request)
    }

    fun close() = database.close()

    private class Database(context: Context) : SQLiteOpenHelper(context, "atelier-ai.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE jobs(id TEXT PRIMARY KEY, owner TEXT NOT NULL, status TEXT NOT NULL, " +
                "stage TEXT, error TEXT, cancel INTEGER NOT NULL DEFAULT 0)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object { private val SYNC = Any() }
}

class AiSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val jobs = AiJobs(applicationContext)
        return try {
            if (jobs.sync(id)) Result.success() else Result.retry()
        } catch (error: MobileHttpError) {
            if (error.status == 401) Result.failure() else Result.retry()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            jobs.close()
        }
    }
}
