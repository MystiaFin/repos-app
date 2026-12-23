package dev.repos.client

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Profile pictures. They are public, so they are fetched without the token, in small sizes, and kept on the phone. */
object Faces {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<HttpUrl, Deferred<ImageBitmap?>>()
    private val memory = object : LruCache<HttpUrl, ImageBitmap>(8 shl 20) {
        override fun sizeOf(key: HttpUrl, value: ImageBitmap) = value.width * value.height * 4
    }

    // A changed picture gets a new address from GitHub, so an old copy is never a wrong one.
    private val kept = CacheControl.Builder().maxStale(30, TimeUnit.DAYS).build()
    private var client: OkHttpClient? = null

    @Synchronized
    private fun client(context: Context) = client ?: OkHttpClient.Builder().cache(Cache(File(context.cacheDir, "faces"), 20L shl 20)).build().also { client = it }

    /** The address of a picture in one of two sizes, so that the same copy serves every list. */
    fun address(url: String?, large: Boolean = false): HttpUrl? = url?.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter("s", if (large) "400" else "120")?.build()

    fun ready(address: HttpUrl?): ImageBitmap? = address?.let(memory::get)

    /** Returns null when there is no picture to get. Many rows asking for the same person share one download. */
    suspend fun load(context: Context, address: HttpUrl): ImageBitmap? = ready(address) ?: running.computeIfAbsent(address) {
        scope.async {
            try {
                client(context.applicationContext).newCall(Request.Builder().url(address).cacheControl(kept).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
                    ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()?.also { memory.put(address, it) }
            } catch (_: Exception) {
                null
            } finally {
                running.remove(address)
            }
        }
    }.await()
}

/** A round profile picture, or the first letter of the name until there is one. [fresh] is one that was just uploaded, which GitHub may not serve yet. */
@Composable
fun Avatar(name: String, url: String?, size: Dp, fresh: ByteArray? = null) {
    val context = LocalContext.current
    val address = remember(url, size) { Faces.address(url, size > 48.dp) }
    var loaded by remember(address) { mutableStateOf(Faces.ready(address)) }
    LaunchedEffect(address) { if (loaded == null && address != null) loaded = Faces.load(context, address) }
    val own = remember(fresh) { fresh?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }
    val image = own ?: loaded
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(name.take(1).uppercase(), color = MaterialTheme.colorScheme.onSecondaryContainer, fontSize = (size.value * .42f).sp)
    }
}

/** Who a row is about. [user] is a person or an organization as GitHub describes them. */
class Face(val name: String, val url: String?) {
    constructor(user: JSONObject?) : this(user?.str("login") ?: "ghost", user?.str("avatar_url"))
}

/** The picture at the start of a row, with a small [icon] in its corner when the row also needs to say what it is. */
@Composable
fun FaceIcon(face: Face, icon: ImageVector?) {
    val app = LocalApp.current
    Box {
        Avatar(face.name, face.url, 40.dp, app.picture.takeIf { face.name == app.me })
        if (icon != null) Icon(
            icon, null,
            Modifier.align(Alignment.BottomEnd).offset(5.dp, 5.dp).size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceBright).padding(3.dp),
        )
    }
}

/** A row for one person that opens their profile. */
@Composable
fun PersonRow(user: JSONObject?, detail: String?, pos: Pos) {
    val app = LocalApp.current
    val face = Face(user)
    Item(face.name, detail, pos = pos, face = face, onClick = if (user == null) null else ({ app.open(UserView(face.name)) }))
}
