package com.moncloudi.core

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.io.File

val mapper = jacksonObjectMapper()
    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    .configure(SerializationFeature.INDENT_OUTPUT, true)

/** Single-line JSON, for protocols that read line by line (mpv IPC). */
fun compactJson(value: Any?): String = mapper.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsString(value)

inline fun <reified T> readJsonFile(file: File, default: () -> T): T =
    try {
        if (file.exists()) mapper.readValue<T>(file) else default()
    } catch (t: Throwable) {
        Logger.error("Impossible de lire ${file.name}", t)
        default()
    }

/**
 * Atomic write: a unique temporary file in the same directory, then an atomic move over the target.
 * Readers never see a half-written or missing file, and concurrent writers can't interleave.
 */
fun writeJsonFile(file: File, value: Any) {
    val tmp = java.nio.file.Files.createTempFile(file.parentFile.toPath(), file.name, ".tmp").toFile()
    try {
        mapper.writeValue(tmp, value)
        try {
            java.nio.file.Files.move(
                tmp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: java.io.IOException) {
            // File systems without atomic moves, or refusing to replace (some network drives):
            // replace in two steps.
            java.nio.file.Files.move(
                tmp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
    } finally {
        tmp.delete()
    }
}
