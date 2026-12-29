package com.github.andreyasadchy.xtra.util.chat

import android.content.Context
import android.graphics.drawable.Drawable
import coil3.imageLoader
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.RequestManager
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.github.andreyasadchy.xtra.BuildConfig
import com.github.andreyasadchy.xtra.model.chat.Emote
import okhttp3.Call
import java.io.InputStream

internal fun Emote.assetUrl(quality: String?) = when (quality) {
    "4" -> url4x ?: url3x ?: url2x ?: url1x
    "3" -> url3x ?: url2x ?: url1x
    "2" -> url2x ?: url1x
    else -> url1x
}

internal fun Context.emoteLoader(url: String?, thirdParty: Boolean) =
    if (thirdParty && isEmoteAsset(url)) emoteAssets.loader else imageLoader

/** A typed model avoids changing the global URL loader, including pasted links to the same CDN. */
internal data class EmoteAssetModel(val url: String) {
    class Factory(private val calls: Call.Factory) : ModelLoaderFactory<EmoteAssetModel, InputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory) = object : ModelLoader<EmoteAssetModel, InputStream> {
            private val delegate = OkHttpUrlLoader(calls)
            override fun handles(model: EmoteAssetModel) = isEmoteAsset(model.url)
            override fun buildLoadData(model: EmoteAssetModel, width: Int, height: Int, options: Options) =
                delegate.buildLoadData(GlideUrl(model.url), width, height, options)
        }

        override fun teardown() = Unit
    }
}

internal fun RequestManager.loadEmote(url: String?, thirdParty: Boolean): RequestBuilder<Drawable> {
    if (thirdParty && url != null && isEmoteAsset(url)) {
        return load(EmoteAssetModel(url)).diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
    }
    val model = if (thirdParty && url != null) GlideUrl(url) { mapOf("User-Agent" to "Xtra/" + BuildConfig.VERSION_NAME) } else url
    return load(model).diskCacheStrategy(DiskCacheStrategy.DATA)
}
