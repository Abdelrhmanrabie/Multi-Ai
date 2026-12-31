package com.multiai.browser.data.catalog

import android.content.Context

/**
 * r259: reads the bundled provider catalog once and hands it out.
 *
 * The file is an asset, not a download: this app is private, and a provider list that depends on somebody's
 * GitHub Pages is a provider list that can change or disappear without the user doing anything. A later round
 * that wants to add providers ships a new asset.
 *
 * Parsing lives in [ProviderCatalogLoader] so it can be tested without a Context; this class is only the file
 * read and the cache, and it deliberately has no error recovery beyond a clear exception: a catalog that cannot
 * be read is a build mistake, not a runtime condition to paper over.
 */
class ProviderCatalogRepository(private val appContext: Context) {

    @Volatile
    private var cached: ProviderCatalog? = null

    fun catalog(): ProviderCatalog {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: ProviderCatalogLoader.parse(readAsset()).also { cached = it }
        }
    }

    private fun readAsset(): String =
        appContext.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }

    companion object {
        const val ASSET_NAME = "provider_catalog.json"
    }
}
