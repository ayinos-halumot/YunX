/*
 * YunX (云析) - A network drive share-link parser and high-speed downloader for Android.
 * Copyright (C) 2026 CYQawa
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.yunx.app.data.network.resolver

import com.yunx.app.R
import com.yunx.app.data.network.video.VideoHttp
import com.yunx.app.data.network.video.VideoMedia
import com.yunx.app.data.network.video.VideoMediaKind
import com.yunx.app.data.network.video.VideoParseResult
import com.yunx.app.data.network.video.VideoPlatform
import com.yunx.app.util.AppStrings
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 一条「外部解析服务」配置。
 *
 * @param template 接口地址模板，支持占位符 \`{url}\`（整条链接，已 URL 编码）与 \`{id}\`（从链接里抠出的数字/字母 id）
 * @param apiKey 需要鉴权时填；会同时以 \`Authorization: <key>\` 与 \`X-API-Key: <key>\` 发送
 */
data class ResolverEndpoint(
    val name: String,
    val template: String,
    val apiKey: String = "",
    val enabled: Boolean = true
)

/** 运行期配置表（设置页改动后立即生效；启动时由 [load] 从设置里读回来） */
object ResolverRegistry {
    val DEFAULT = listOf(
        ResolverEndpoint(
            name = "Fxtwitter（X 备用，免费）",
            template = "https://api.fxtwitter.com/i/status/{id}"
        ),
        ResolverEndpoint(
            name = "通用 JSON 接口（自定义，需自己填地址）",
            template = "https://your-service.example/parse?url={url}",
            enabled = false
        ),
        ResolverEndpoint(
            name = "本机 wx_channels_download",
            template = "http://127.0.0.1:2022/parse?url={url}",
            enabled = false
        )
    )

    @Volatile
    private var current: List<ResolverEndpoint> = DEFAULT

    fun endpoints(): List<ResolverEndpoint> = current

    fun load(json: String) {
        current = decode(json) ?: DEFAULT
    }

    fun setAll(list: List<ResolverEndpoint>): String {
        current = list
        return encode(list)
    }

    fun encode(list: List<ResolverEndpoint>): String {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("name", e.name)
                    .put("template", e.template)
                    .put("apiKey", e.apiKey)
                    .put("enabled", e.enabled)
            )
        }
        return arr.toString()
    }

    fun decode(json: String): List<ResolverEndpoint>? {
        if (json.isBlank()) return null
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return null
        val list = ArrayList<ResolverEndpoint>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").ifBlank { "解析服务" }
            val template = o.optString("template")
            if (template.isBlank()) continue
            list += ResolverEndpoint(
                name = name,
                template = template,
                apiKey = o.optString("apiKey"),
                enabled = o.optBoolean("enabled", true)
            )
        }
        return list
    }
}

/**
 * 外部解析服务调度：按配置顺序逐个尝试，成功即返回。
 *
 * 适配方式对返回结构**尽量宽松**：直接把响应体当文本扫出 mp4 / 图片直链、标题、封面，
 * 这样商业接口、自建服务、Fxtwitter 这类 JSON 都能接（不同服务的字段名差异不影响）。
 */
object ResolverHub {

    private val MP4 = Regex("""https?://[^"'s<>\]+?.mp4[^"'s<>\]*""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""https?://[^"'s<>\]+?.(?:jpg|jpeg|png|webp)[^"'s<>\]*""", RegexOption.IGNORE_CASE)

    suspend fun resolve(rawUrl: String): VideoParseResult? {
        val list = ResolverRegistry.endpoints().filter { it.enabled && it.template.isNotBlank() }
        for (e in list) {
            val target = buildUrl(e, rawUrl) ?: continue
            val headers = buildMap {
                put("User-Agent", VideoHttp.UA_CHROME)
                put("Accept", "application/json, text/plain, */*")
                if (e.apiKey.isNotBlank()) {
                    put("Authorization", e.apiKey)
                    put("X-API-Key", e.apiKey)
                }
            }
            val body = runCatching {
                val r = VideoHttp.request(target, headers = headers)
                if (r.status in 200..299) r.body else ""
            }.getOrNull().orEmpty()
            if (body.isBlank()) continue
            val result = runCatching { parseBody(body, rawUrl) }.getOrNull()
            if (result != null && result.medias.isNotEmpty()) return result
        }
        return null
    }

    /** 探测某个地址是否能被任一解析服务处理（设置页「测试」用） */
    suspend fun test(endpoint: ResolverEndpoint, rawUrl: String): String {
        val target = buildUrl(endpoint, rawUrl) ?: return AppStrings.get(R.string.rs_resolver_bad_template)
        val headers = buildMap {
            put("User-Agent", VideoHttp.UA_CHROME)
            if (endpoint.apiKey.isNotBlank()) {
                put("Authorization", endpoint.apiKey)
                put("X-API-Key", endpoint.apiKey)
            }
        }
        return runCatching {
            val r = VideoHttp.request(target, headers = headers)
            if (r.status !in 200..299) return AppStrings.get(R.string.rs_resolver_http_error, r.status)
            val res = parseBody(r.body, rawUrl)
            if (res == null || res.medias.isEmpty()) AppStrings.get(R.string.rs_resolver_no_media)
            else AppStrings.get(R.string.rs_resolver_ok, res.medias.size)
        }.getOrElse { AppStrings.get(R.string.rs_resolver_failed, it.message.orEmpty()) }
    }

    private fun buildUrl(e: ResolverEndpoint, rawUrl: String): String? {
        if (!e.template.contains("{url}") && !e.template.contains("{id}")) return null
        val id = Regex("""(?:status(?:es)?|sph)[/=]([0-9A-Za-z_-]{4,})""").find(rawUrl)?.groupValues?.getOrNull(1).orEmpty()
        return e.template
            .replace("{url}", URLEncoder.encode(rawUrl, "UTF-8"))
            .replace("{id}", id)
    }

    /** 宽松解析：先从 JSON 里找标题/封面，再扫出所有媒体直链 */
    private fun parseBody(body: String, rawUrl: String): VideoParseResult? {
        val videos = LinkedHashSet<String>()
        val images = LinkedHashSet<String>()
        MP4.findAll(body).forEach { videos += it.value.replace("\\u0026", "&").replace("\\/", "/") }
        IMAGE.findAll(body).forEach { images += it.value.replace("\\u0026", "&").replace("\\/", "/") }

        var title = ""
        var cover = ""
        runCatching {
            val json = JSONObject(body)
            title = firstString(json, listOf("title", "desc", "description", "text", "caption"))
                ?: (json.optJSONObject("tweet")?.optString("text").orEmpty())
            cover = firstString(json, listOf("cover", "coverUrl", "cover_url", "poster", "thumb", "pic", "thumbnail"))
                ?: (json.optJSONObject("tweet")?.optJSONObject("media")?.optJSONArray("all")
                    ?.let { a -> if (a.length() > 0) a.optJSONObject(0)?.optString("thumbnail_url").orEmpty() else "" }
                    .orEmpty())
        }

        if (videos.isEmpty() && images.isEmpty()) return null
        val headers = mapOf("User-Agent" to VideoHttp.UA_CHROME, "Referer" to "https://mp.weixin.qq.com/")
        val medias = ArrayList<VideoMedia>()
        var vi = 0
        videos.forEach { u ->
            vi += 1
            medias += VideoMedia(
                url = u,
                kind = VideoMediaKind.VIDEO,
                fileName = "resolved_video_$vi.mp4",
                headers = headers,
                thumbnail = cover
            )
        }
        var ii = 0
        images.forEach { u ->
            ii += 1
            medias += VideoMedia(
                url = u,
                kind = VideoMediaKind.IMAGE,
                fileName = "resolved_$ii.jpg",
                headers = headers,
                quality = AppStrings.get(R.string.em_quality_original)
            )
        }
        return VideoParseResult(
            platform = VideoPlatform.WECHAT_MP,
            title = title.ifBlank { "resolved_${System.currentTimeMillis()}" }.take(80),
            author = "",
            authorId = "",
            avatar = "",
            cover = cover.ifBlank { images.firstOrNull().orEmpty() },
            text = title,
            timestampSeconds = 0L,
            url = rawUrl,
            medias = medias
        )
    }

    private fun firstString(json: JSONObject, keys: List<String>): String {
        for (k in keys) {
            val v = json.optString(k)
            if (v.isNotBlank()) return v
        }
        // 常见嵌套：data / result / video
        for (parent in listOf("data", "result", "video", "author")) {
            val o = json.optJSONObject(parent) ?: continue
            for (k in keys) {
                val v = o.optString(k)
                if (v.isNotBlank()) return v
            }
        }
        return ""
    }
}
