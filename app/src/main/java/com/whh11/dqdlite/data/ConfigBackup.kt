package com.whh11.dqdlite.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File

/**
 * 本地配置备份文件：把 SharedPreferences 里的个人设置、关注球队、主队、收藏、历史等
 * 写成一个明文 JSON，存放在公共「下载」目录 `Download/DQD-Lite/dqd_lite_config.json`。
 *
 * 放在公共下载目录而不是应用私有目录，是因为卸载应用会清空私有目录；
 * 公共目录里的文件在卸载/重装后仍然保留，重装首次启动时可自动恢复。
 */
internal object ConfigBackup {
    const val DISPLAY_NAME = "dqd_lite_config.json"
    const val RELATIVE_PATH = "Download/DQD-Lite/"
    const val DISPLAY_PATH = "下载/DQD-Lite/$DISPLAY_NAME"

    fun write(context: Context, json: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(context, json)
        } else {
            writeViaFile(json)
        }
    }.getOrDefault(false)

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(context: Context, json: String): Boolean {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.Downloads.DISPLAY_NAME}=? AND ${MediaStore.Downloads.RELATIVE_PATH}=?"
        val args = arrayOf(DISPLAY_NAME, RELATIVE_PATH)
        var target: Uri? = null
        runCatching {
            resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, args, null)?.use { c ->
                if (c.moveToFirst()) {
                    target = Uri.withAppendedPath(collection, c.getLong(0).toString())
                    // 同名重复备份清理掉，只保留一份
                    while (c.moveToNext()) {
                        val dup = c.getLong(0)
                        runCatching { resolver.delete(Uri.withAppendedPath(collection, dup.toString()), null, null) }
                    }
                }
            }
        }
        if (target == null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, DISPLAY_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            target = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return false
        }
        val uri = target ?: return false
        val written = runCatching {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            } != null
        }.getOrDefault(false)
        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        runCatching { resolver.update(uri, done, null, null) }
        return written
    }

    private fun publicFile(): File =
        File(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DQD-Lite"),
            DISPLAY_NAME
        )

    private fun writeViaFile(json: String): Boolean {
        val f = publicFile()
        f.parentFile?.mkdirs()
        f.writeText(json, Charsets.UTF_8)
        return true
    }

    /**
     * 读取顺序：
     * 1. 直接按公共下载路径读（API 29 以下必通；部分 ROM 在分区存储下也放行）；
     * 2. MediaStore.Downloads 查询本包/已授权归属的记录再打开。
     * 重装后归属可能变化，若两条路都被系统拦截则返回 null，此时可在设置页手动恢复。
     */
    fun read(context: Context): String? {
        runCatching {
            val f = publicFile()
            if (f.isFile) return f.readText(Charsets.UTF_8)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val selection = "${MediaStore.Downloads.DISPLAY_NAME}=?"
                val args = arrayOf(DISPLAY_NAME)
                resolver.query(collection, arrayOf(MediaStore.Downloads._ID), selection, args, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val uri = Uri.withAppendedPath(collection, c.getLong(0).toString())
                        resolver.openInputStream(uri)?.use { input ->
                            return input.readBytes().toString(Charsets.UTF_8)
                        }
                    }
                }
            }
        }
        return null
    }
}
