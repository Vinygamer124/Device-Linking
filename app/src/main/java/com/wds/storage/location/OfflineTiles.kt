package com.wds.storage.location

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.util.MapTileIndex

/**
 * Lấy ô bản đồ từ app Offline Map (nếu đã cài) qua ContentProvider của nó; ô nào không có thì
 * osmdroid chuyển sang bộ nhớ đệm/tải mạng như cũ.
 */
object OfflineTiles {
    // Bản release trước, bản debug sau.
    private val AUTHORITIES = listOf("app.offlinemap.tiles", "app.offlinemap.debug.tiles")

    private fun authority(ctx: Context): String? =
        AUTHORITIES.firstOrNull { ctx.packageManager.resolveContentProvider(it, 0) != null }

    fun isAvailable(ctx: Context): Boolean = authority(ctx) != null

    /** [skipSource]: tên nguồn không được thay bằng ô offline (ảnh vệ tinh). */
    fun tileProvider(ctx: Context, source: ITileSource, skipSource: String): MapTileProviderBasic {
        val app = ctx.applicationContext
        val provider = Provider(app, source)
        authority(app)?.let { provider.addOffline(Module(app.contentResolver, it, source, skipSource)) }
        return provider
    }

    private class Provider(ctx: Context, source: ITileSource) : MapTileProviderBasic(ctx, source) {
        fun addOffline(module: MapTileModuleProviderBase) {
            mTileProviderList.add(0, module)
        }
    }

    private class Module(
        private val resolver: ContentResolver,
        private val authority: String,
        @Volatile private var source: ITileSource,
        private val skipSource: String,
    ) : MapTileModuleProviderBase(2, 40) {
        override fun getName() = "OfflineMap"
        override fun getThreadGroupName() = "offlinemap"
        override fun getUsesDataConnection() = false
        override fun getMinimumZoomLevel() = 0
        override fun getMaximumZoomLevel() = 19
        override fun setTileSource(tileSource: ITileSource) {
            source = tileSource
        }

        override fun getTileLoader(): TileLoader = object : TileLoader() {
            override fun loadTile(pMapTileIndex: Long): Drawable? {
                if (source.name() == skipSource) return null
                val uri = Uri.parse(
                    "content://$authority/tile/${MapTileIndex.getZoom(pMapTileIndex)}/" +
                        "${MapTileIndex.getX(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}",
                )
                // Không có app, không có dữ liệu vùng này, bị từ chối, app kia crash: đều dùng nguồn kế tiếp.
                return runCatching {
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { BitmapDrawable(it) }
                }.getOrNull()
            }
        }
    }
}
