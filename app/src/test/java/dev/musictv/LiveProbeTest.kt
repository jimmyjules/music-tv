package dev.musictv

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.pages.home
import com.metrolist.innertubex.pages.searchPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import com.metrolist.innertubex.InnerTubeLogger

/** Live network probe, only runs with -Dlive=true. */
class LiveProbeTest {
    @Test
    fun probe() = runBlocking {
        assumeTrue(System.getProperty("live") == "true" || System.getenv("LIVE") == "1")
        val http = HttpClient(OkHttp)
        val client = InnerTube(httpClient = http)
        val home = client.home() // also warms up the session (cold sessions often get no direct stream)
        println("HOME sections=" + home.sections.size + " first=" + home.sections.firstOrNull()?.title)
        val res = client.searchPage("Daft Punk Get Lucky", null)
        println("SEARCH items=" + res.items.size + " first=" + res.items.firstOrNull())
        val configStore = RemotePlayerConfigStore(httpClient = client.httpClient, repository = PlayerConfigRepository.disabled())
        val cipher = YouTubeCipherService(client.httpClient, configStore)
        val extractor = InnerTubeExtractor(
            configParser = YtConfigParserImpl(client.httpClient, client, configStore, cipherService = cipher),
            cipherService = cipher,
            innerTube = client,
        )
        val s = extractor.extract(videoId = "5NV6Rdv1a3I", hints = ContentHints(wantVideo = false), audioQuality = AudioQuality.HIGH)!!
        println("STREAM client=${s.clientName} profile=${s.profileId} itag=${s.itag} mime=${s.mimeType} sabr=${s.sabrBootstrap != null} urlHost=" + s.audioUrl.substringAfter("://").substringBefore("/"))
    }
}
