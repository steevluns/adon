package acr.browser.lightning.search.engine

import acr.browser.lightning.R

/**
 * Search video results through the public SearXNG metasearch instance.
 *
 * The videos category lets the instance aggregate whichever video-search
 * engines are enabled by its administrator (for example, Bing Videos).
 */
class VideoSearch : BaseSearchEngine(
    "file:///android_asset/lightning.png",
    "https://search.jeremyh.xyz/search?categories=videos&q=",
    R.string.search_engine_video
)
