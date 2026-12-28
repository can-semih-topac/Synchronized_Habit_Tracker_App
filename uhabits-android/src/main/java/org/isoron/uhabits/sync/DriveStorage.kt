/*
 * Copyright (C) 2026 Can Semih Topaç
 *
 * This file is part of Alışkanlık+, which is based on Loop Habit Tracker.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.isoron.uhabits.core.sync.SyncFile
import org.isoron.uhabits.core.sync.SyncStorage
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_NO_CONTENT
import java.net.HttpURLConnection.HTTP_OK
import java.net.HttpURLConnection.HTTP_UNAUTHORIZED
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Google Drive answered with an error. */
class DriveException(val code: Int, message: String) : Exception("Drive error $code: $message")

/** Provides access tokens. A token that was refused by the server must not be returned again. */
interface TokenSource {
    suspend fun getToken(): String
    suspend fun discardToken(token: String)
}

/**
 * Stores files in the app data folder of the user's Google Drive. This folder is hidden from the
 * user, and this app has no access to anything outside of it.
 */
class DriveStorage(
    private val tokens: TokenSource,
    private val server: String = "https://www.googleapis.com"
) : SyncStorage {

    override suspend fun list(): List<SyncFile> {
        val response = request(
            "GET",
            "/drive/v3/files?spaces=appDataFolder&pageSize=1000&orderBy=modifiedTime%20desc&fields=files(id,name)"
        )
        val files = JSONObject(response!!.decodeToString()).getJSONArray("files")
        return (0 until files.length()).map { files.getJSONObject(it) }
            .filter { it.getString("name").endsWith(EXTENSION) }
            .map { SyncFile(it.getString("id"), it.getString("name").removeSuffix(EXTENSION)) }
    }

    override suspend fun read(file: SyncFile): String? {
        val response = request("GET", "/drive/v3/files/${file.id}?alt=media") ?: return null
        return GZIPInputStream(response.inputStream()).bufferedReader().use { it.readText() }
    }

    override suspend fun create(name: String, content: String): SyncFile {
        val metadata = JSONObject()
            .put("name", name + EXTENSION)
            .put("parents", org.json.JSONArray().put("appDataFolder"))
        val body = ByteArrayOutputStream()
        fun write(text: String) = body.write(text.encodeToByteArray())
        write("--$BOUNDARY\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n")
        write("--$BOUNDARY\r\nContent-Type: application/gzip\r\n\r\n")
        val compressed = ByteArrayOutputStream()
        GZIPOutputStream(compressed).use { it.write(content.encodeToByteArray()) }
        compressed.writeTo(body)
        write("\r\n--$BOUNDARY--\r\n")
        val response = request(
            "POST",
            "/upload/drive/v3/files?uploadType=multipart&fields=id",
            body.toByteArray()
        )
        return SyncFile(JSONObject(response!!.decodeToString()).getString("id"), name)
    }

    override suspend fun delete(file: SyncFile) {
        request("DELETE", "/drive/v3/files/${file.id}")
    }

    /** Returns the body of the response, or null if the file does not exist. */
    private suspend fun request(method: String, path: String, body: ByteArray? = null): ByteArray? {
        val token = tokens.getToken()
        return try {
            send(token, method, path, body)
        } catch (e: DriveException) {
            if (e.code != HTTP_UNAUTHORIZED) throw e
            // Tokens expire after one hour
            tokens.discardToken(token)
            send(tokens.getToken(), method, path, body)
        }
    }

    private suspend fun send(token: String, method: String, path: String, body: ByteArray?): ByteArray? =
        withContext(Dispatchers.IO) {
            val connection = URL(server + path).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.requestMethod = method
                connection.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "multipart/related; boundary=$BOUNDARY")
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                when (val code = connection.responseCode) {
                    HTTP_OK, HTTP_NO_CONTENT -> connection.inputStream.use { it.readBytes() }
                    HTTP_NOT_FOUND -> if (body == null) null else throw DriveException(code, "Not found")
                    else -> throw DriveException(code, readError(connection))
                }
            } finally {
                connection.disconnect()
            }
        }

    private fun readError(connection: HttpURLConnection): String = try {
        connection.errorStream?.use { it.readBytes().decodeToString().take(500) } ?: ""
    } catch (e: IOException) {
        ""
    }

    companion object {
        private const val EXTENSION = ".txt.gz"
        private const val BOUNDARY = "aliskanlikplus-3b9f1c7e52"
    }
}
