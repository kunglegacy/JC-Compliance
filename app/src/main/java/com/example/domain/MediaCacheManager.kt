package com.example.domain

import android.content.Context
import android.os.StatFs
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent Zero-Egress Backblaze B2 Media Cache (2 GB Adaptive Budget + LRU Eviction).
 *
 * Stores downloaded and uploaded evidence/avatar binaries in `noBackupFilesDir/jcb_b2_media_cache_v1`
 * keyed by canonical normalized B2 object path so assets download at most once per device and
 * newly uploaded photos, videos, audio memos, documents, and thumbnails play back directly from
 * local storage with zero Backblaze B2 download egress.
 */
object MediaCacheManager {

    const val MAX_CACHE_TOTAL_BYTES: Long = 2L * 1024L * 1024L * 1024L // 2 GB
    const val MAX_CACHE_ITEM_BYTES: Long = 150L * 1024L * 1024L       // 150 MB
    const val MIN_FALLBACK_CACHE_BYTES: Long = 250L * 1024L * 1024L   // 250 MB
    const val MIN_CONSTRAINED_CACHE_BYTES: Long = 64L * 1024L * 1024L // 64 MB
    private const val EMERGENCY_EVICT_MIN_BYTES: Long = 50L * 1024L * 1024L // 50 MB
    private const val CACHE_DIR_NAME = "jcb_b2_media_cache_v1"
    private const val INDEX_FILE_NAME = "cache_index_v1.json"

    private data class CacheEntryMeta(
        val key: String,
        val fileName: String,
        val mimeType: String,
        val sizeBytes: Long,
        var lastAccessedAt: Long,
        val source: String
    )

    @Volatile
    private var initialized = false

    @Volatile
    private var indexLoaded = false

    private val indexLock = Any()
    private val activeFilePaths = ConcurrentHashMap<String, String>()
    private val cacheEntries = LinkedHashMap<String, CacheEntryMeta>()
    private val inFlightFetches = ConcurrentHashMap<String, CompletableDeferred<Result<File>>>()

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val loader = ImageLoader.Builder(appCtx)
                .memoryCache {
                    MemoryCache.Builder(appCtx)
                        .maxSizePercent(0.20)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(appCtx.cacheDir, "coil_media_cache"))
                        .maxSizeBytes(150L * 1024L * 1024L)
                        .build()
                }
                .respectCacheHeaders(false)
                .crossfade(true)
                .build()
            Coil.setImageLoader(loader)
            initialized = true
        }
    }

    /**
     * Strips rotating query tokens (?Authorization=..., ?token=...) or proxy prefixes
     * so avatars and evidence media share one canonical cache key across signed URL renewals.
     */
    fun canonicalObjectKey(rawPathOrUrl: String): String {
        val raw = rawPathOrUrl.trim()
        if (raw.isBlank()) return ""
        val lower = raw.lowercase(Locale.US)

        if (lower.contains("/api/storage/b2/file")) {
            val qIdx = raw.indexOf('?')
            if (qIdx >= 0 && qIdx < raw.length - 1) {
                for (pair in raw.substring(qIdx + 1).split('&')) {
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0 && pair.substring(0, eqIdx) == "path") {
                        val decoded = runCatching {
                            URLDecoder.decode(pair.substring(eqIdx + 1), "UTF-8")
                        }.getOrDefault(pair.substring(eqIdx + 1))
                        if (decoded.isNotBlank()) return decoded.trimStart('/')
                    }
                }
            }
        }

        if (lower.contains("/file/") && (lower.startsWith("http://") || lower.startsWith("https://"))) {
            val afterFile = raw.substring(lower.indexOf("/file/") + 6).substringBefore('?')
            val slashIdx = afterFile.indexOf('/')
            if (slashIdx > 0 && slashIdx < afterFile.length - 1) {
                return runCatching {
                    URLDecoder.decode(afterFile.substring(slashIdx + 1), "UTF-8")
                }.getOrDefault(afterFile.substring(slashIdx + 1)).trimStart('/')
            }
        }

        if (lower.startsWith("b2://")) {
            val withoutScheme = raw.substring(5).substringBefore('?').trimStart('/')
            val evIdx = withoutScheme.indexOf("evidence/")
            val avIdx = withoutScheme.indexOf("avatars/")
            return when {
                evIdx >= 0 -> withoutScheme.substring(evIdx)
                avIdx >= 0 -> withoutScheme.substring(avIdx)
                withoutScheme.contains("/") -> withoutScheme.substringAfter("/")
                else -> withoutScheme
            }.trimStart('/')
        }

        if (lower.contains("supabase.co/storage/v1/object/")) {
            return raw.substringBefore('?')
        }

        return raw.substringBefore('?').trimStart('/')
    }

    fun isCacheableMediaPath(rawPathOrUrl: String): Boolean {
        val canonical = canonicalObjectKey(rawPathOrUrl).lowercase(Locale.US)
        if (canonical.isBlank()) return false
        if (canonical.startsWith("term-archive/") || canonical.contains("/term-archive/")) return false
        if (canonical.endsWith(".sql")) return false
        return true
    }

    /**
     * Dynamically calculates safe disk cache ceiling from device storage metrics:
     * `min(2 GB, 70% of total volume, currentCacheUsage + 75% of free space)`
     * while staying at least [MIN_CONSTRAINED_CACHE_BYTES] unless physical disk is full.
     */
    fun resolveEffectiveCacheBudgetBytes(
        totalStorageBytes: Long,
        availableStorageBytes: Long,
        currentCacheUsageBytes: Long
    ): Long {
        if (totalStorageBytes <= 0L || availableStorageBytes < 0L) {
            return MIN_FALLBACK_CACHE_BYTES
        }
        val seventyPctTotal = (totalStorageBytes * 0.70).toLong()
        val usagePlusHeadroom = currentCacheUsageBytes.coerceAtLeast(0L) + (availableStorageBytes * 0.75).toLong()
        val computed = minOf(MAX_CACHE_TOTAL_BYTES, seventyPctTotal, usagePlusHeadroom)
        return computed.coerceAtLeast(MIN_CONSTRAINED_CACHE_BYTES)
    }

    fun resolveEffectiveCacheBudgetBytes(context: Context, currentCacheUsageBytes: Long): Long {
        return runCatching {
            val dir = cacheRootDir(context)
            val stat = StatFs(dir.absolutePath)
            resolveEffectiveCacheBudgetBytes(
                totalStorageBytes = stat.totalBytes,
                availableStorageBytes = stat.availableBytes,
                currentCacheUsageBytes = currentCacheUsageBytes
            )
        }.getOrDefault(MIN_FALLBACK_CACHE_BYTES)
    }

    fun avatarCacheKey(rawPathOrUrl: String): String {
        val canonical = canonicalObjectKey(rawPathOrUrl).ifBlank { rawPathOrUrl.trim() }
        return "avatar_$canonical"
    }

    fun evidenceCacheKey(rawPathOrUrl: String): String {
        val canonical = canonicalObjectKey(rawPathOrUrl).ifBlank { rawPathOrUrl.trim() }
        return "evidence_$canonical"
    }

    @OptIn(ExperimentalCoilApi::class)
    fun hasCachedDiskEntry(context: Context, cacheKey: String): Boolean {
        if (cacheKey.isBlank()) return false
        ensureInitialized(context)
        return runCatching {
            val diskCache = Coil.imageLoader(context.applicationContext).diskCache ?: return false
            diskCache.openSnapshot(cacheKey)?.use { true } ?: false
        }.getOrDefault(false)
    }

    /**
     * Synchronous fast-path check using the in-memory object map (`activeFilePaths`).
     */
    fun getInMemoryCachedFile(rawPathOrUrl: String): File? {
        val key = canonicalObjectKey(rawPathOrUrl)
        if (key.isBlank()) return null
        val path = activeFilePaths[key] ?: return null
        val file = File(path)
        return if (file.exists() && file.length() > 0L) file else {
            activeFilePaths.remove(key)
            null
        }
    }

    /**
     * Looks up a persisted cached file by canonical B2 path and updates LRU access timestamp.
     */
    suspend fun getCachedMediaFile(context: Context, rawPathOrUrl: String): File? = withContext(Dispatchers.IO) {
        val key = canonicalObjectKey(rawPathOrUrl)
        if (key.isBlank() || !isCacheableMediaPath(key)) return@withContext null

        getInMemoryCachedFile(key)?.let { cached ->
            touchMediaCacheAccess(context, key)
            return@withContext cached
        }

        val appCtx = context.applicationContext
        val dir = cacheRootDir(appCtx)
        synchronized(indexLock) {
            ensureIndexLoadedLocked(dir)
            val meta = cacheEntries[key] ?: return@withContext null
            val target = File(dir, meta.fileName)
            if (!target.exists() || target.length() <= 0L) {
                cacheEntries.remove(key)
                activeFilePaths.remove(key)
                persistIndexLocked(dir)
                return@withContext null
            }
            meta.lastAccessedAt = System.currentTimeMillis()
            activeFilePaths[key] = target.absolutePath
            persistIndexLocked(dir)
            target
        }
    }

    /**
     * Persists raw uploaded or downloaded media bytes into the persistent 2 GB LRU cache.
     */
    suspend fun cacheMediaBytes(
        context: Context,
        rawPathOrUrl: String,
        bytes: ByteArray,
        mimeType: String = "",
        source: String = "downloaded"
    ): File? = withContext(Dispatchers.IO) {
        if (bytes.isEmpty() || bytes.size.toLong() > MAX_CACHE_ITEM_BYTES) return@withContext null
        val key = canonicalObjectKey(rawPathOrUrl)
        if (!isCacheableMediaPath(key)) return@withContext null

        val appCtx = context.applicationContext
        val dir = cacheRootDir(appCtx)
        val ext = inferExtension(key, mimeType)
        val safeFileName = "${sha256Hex(key)}.$ext"
        val target = File(dir, safeFileName)

        writeBytesWithLruAndRecovery(
            context = appCtx,
            dir = dir,
            key = key,
            target = target,
            bytesSize = bytes.size.toLong(),
            mimeType = mimeType,
            source = source
        ) { outFile ->
            FileOutputStream(outFile).use { it.write(bytes) }
        }
    }

    /**
     * Copies a local staged/downloaded file into the persistent 2 GB LRU cache.
     */
    suspend fun cacheMediaFile(
        context: Context,
        rawPathOrUrl: String,
        sourceFile: File,
        mimeType: String = "",
        source: String = "downloaded"
    ): File? = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() <= 0L || sourceFile.length() > MAX_CACHE_ITEM_BYTES) {
            return@withContext null
        }
        val key = canonicalObjectKey(rawPathOrUrl)
        if (!isCacheableMediaPath(key)) return@withContext null

        val appCtx = context.applicationContext
        val dir = cacheRootDir(appCtx)
        val ext = inferExtension(key, mimeType.ifBlank { sourceFile.extension })
        val safeFileName = "${sha256Hex(key)}.$ext"
        val target = File(dir, safeFileName)

        writeBytesWithLruAndRecovery(
            context = appCtx,
            dir = dir,
            key = key,
            target = target,
            bytesSize = sourceFile.length(),
            mimeType = mimeType,
            source = source
        ) { outFile ->
            if (sourceFile.absolutePath != outFile.absolutePath) {
                sourceFile.inputStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    /**
     * Evicts a deleted or replaced media object from disk, memory map, and Coil caches.
     */
    @OptIn(ExperimentalCoilApi::class)
    suspend fun evictCachedMedia(context: Context, rawPathOrUrl: String) = withContext(Dispatchers.IO) {
        val key = canonicalObjectKey(rawPathOrUrl)
        if (key.isBlank()) return@withContext
        val appCtx = context.applicationContext
        val dir = cacheRootDir(appCtx)

        synchronized(indexLock) {
            ensureIndexLoadedLocked(dir)
            val removed = cacheEntries.remove(key)
            activeFilePaths.remove(key)
            if (removed != null) {
                runCatching { File(dir, removed.fileName).delete() }
                persistIndexLocked(dir)
            }
        }

        runCatching {
            val loader = Coil.imageLoader(appCtx)
            val evKey = evidenceCacheKey(key)
            val avKey = avatarCacheKey(key)
            loader.memoryCache?.remove(MemoryCache.Key(evKey))
            loader.memoryCache?.remove(MemoryCache.Key(avKey))
            loader.diskCache?.remove(evKey)
            loader.diskCache?.remove(avKey)
        }
    }

    /**
     * Deduplicates concurrent remote fetches for the exact same canonical B2 object key.
     */
    suspend fun deduplicatedFetch(
        rawPathOrUrl: String,
        fetcher: suspend () -> Result<File>
    ): Result<File> {
        val key = canonicalObjectKey(rawPathOrUrl).ifBlank { rawPathOrUrl.trim() }
        val newDeferred = CompletableDeferred<Result<File>>()
        val existing = inFlightFetches.putIfAbsent(key, newDeferred)
        if (existing != null) {
            return existing.await()
        }
        return try {
            val res = fetcher()
            newDeferred.complete(res)
            res
        } catch (t: Throwable) {
            val fail = Result.failure<File>(t)
            newDeferred.complete(fail)
            fail
        } finally {
            inFlightFetches.remove(key, newDeferred)
        }
    }

    private fun touchMediaCacheAccess(context: Context, key: String) {
        val dir = cacheRootDir(context.applicationContext)
        synchronized(indexLock) {
            ensureIndexLoadedLocked(dir)
            cacheEntries[key]?.let {
                it.lastAccessedAt = System.currentTimeMillis()
                persistIndexLocked(dir)
            }
        }
    }

    private fun writeBytesWithLruAndRecovery(
        context: Context,
        dir: File,
        key: String,
        target: File,
        bytesSize: Long,
        mimeType: String,
        source: String,
        writer: (File) -> Unit
    ): File? {
        synchronized(indexLock) {
            ensureIndexLoadedLocked(dir)
            val currentUsage = totalCachedBytesLocked()
            val budget = resolveEffectiveCacheBudgetBytes(context, currentUsage)
            if (currentUsage + bytesSize > budget) {
                val targetFree = ((currentUsage + bytesSize) - budget).coerceAtLeast(bytesSize)
                evictLeastRecentlyUsedLocked(dir, bytesToFree = targetFree, excludeKey = key)
            }

            fun attemptWrite(): File? {
                val tmp = File(dir, "${target.name}.tmp")
                return try {
                    writer(tmp)
                    if (!tmp.exists() || tmp.length() <= 0L) {
                        runCatching { tmp.delete() }
                        return null
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    val now = System.currentTimeMillis()
                    cacheEntries[key] = CacheEntryMeta(
                        key = key,
                        fileName = target.name,
                        mimeType = mimeType,
                        sizeBytes = target.length(),
                        lastAccessedAt = now,
                        source = source
                    )
                    activeFilePaths[key] = target.absolutePath
                    persistIndexLocked(dir)
                    target
                } catch (io: IOException) {
                    runCatching { tmp.delete() }
                    throw io
                }
            }

            return try {
                attemptWrite()
            } catch (_: IOException) {
                val emergencyBytes = maxOf(bytesSize * 2L, EMERGENCY_EVICT_MIN_BYTES)
                evictLeastRecentlyUsedLocked(dir, bytesToFree = emergencyBytes, excludeKey = key)
                runCatching { attemptWrite() }.getOrNull()
            }
        }
    }

    private fun totalCachedBytesLocked(): Long =
        cacheEntries.values.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    private fun evictLeastRecentlyUsedLocked(
        dir: File,
        bytesToFree: Long,
        excludeKey: String? = null
    ) {
        var freed = 0L
        val sorted = cacheEntries.values
            .filter { it.key != excludeKey }
            .sortedBy { it.lastAccessedAt }
        for (entry in sorted) {
            if (freed >= bytesToFree) break
            cacheEntries.remove(entry.key)
            activeFilePaths.remove(entry.key)
            val file = File(dir, entry.fileName)
            val len = if (file.exists()) file.length() else entry.sizeBytes
            runCatching { file.delete() }
            freed += len.coerceAtLeast(0L)
        }
        persistIndexLocked(dir)
    }

    private fun cacheRootDir(context: Context): File {
        val base = context.noBackupFilesDir ?: context.filesDir ?: context.cacheDir
        return File(base, CACHE_DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    private fun ensureIndexLoadedLocked(dir: File) {
        if (indexLoaded) return
        val indexFile = File(dir, INDEX_FILE_NAME)
        if (indexFile.exists()) {
            runCatching {
                val arr = JSONArray(indexFile.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key", "").trim()
                    val fileName = o.optString("fileName", "").trim()
                    if (key.isBlank() || fileName.isBlank()) continue
                    val f = File(dir, fileName)
                    if (!f.exists() || f.length() <= 0L) continue
                    val meta = CacheEntryMeta(
                        key = key,
                        fileName = fileName,
                        mimeType = o.optString("mimeType", ""),
                        sizeBytes = f.length(),
                        lastAccessedAt = o.optLong("lastAccessedAt", f.lastModified()),
                        source = o.optString("source", "downloaded")
                    )
                    cacheEntries[key] = meta
                    activeFilePaths[key] = f.absolutePath
                }
            }
        }
        indexLoaded = true
    }

    private fun persistIndexLocked(dir: File) {
        runCatching {
            val arr = JSONArray()
            cacheEntries.values.forEach { e ->
                arr.put(JSONObject().apply {
                    put("key", e.key)
                    put("fileName", e.fileName)
                    put("mimeType", e.mimeType)
                    put("sizeBytes", e.sizeBytes)
                    put("lastAccessedAt", e.lastAccessedAt)
                    put("source", e.source)
                })
            }
            File(dir, INDEX_FILE_NAME).writeText(arr.toString())
        }
    }

    private fun inferExtension(key: String, mimeOrExt: String): String {
        val cleanMime = mimeOrExt.lowercase(Locale.US).substringBefore(';').trim()
        when (cleanMime) {
            "image/webp" -> return "webp"
            "image/png" -> return "png"
            "image/jpeg", "image/jpg" -> return "jpg"
            "video/mp4" -> return "mp4"
            "video/webm" -> return "webm"
            "video/quicktime" -> return "mov"
            "audio/mp4", "audio/m4a", "audio/aac" -> return "m4a"
            "audio/mpeg" -> return "mp3"
            "application/pdf" -> return "pdf"
        }
        val fromKey = key.substringAfterLast('.', "").lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "")
        if (fromKey.length in 2..5) return fromKey
        val fromArg = mimeOrExt.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        if (fromArg.length in 2..5) return fromArg
        return "bin"
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
