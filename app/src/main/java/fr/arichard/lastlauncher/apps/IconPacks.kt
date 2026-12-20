package fr.arichard.lastlauncher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import org.xmlpull.v1.XmlPullParser
import java.time.LocalDate

/**
 * Installed icon packs and the drawables they supply. Discovery and resource
 * reads stay off the UI thread; [LoadedIconPack.resolve] is called from the
 * app-repo executor while warming [AppRepository]'s icon cache.
 */
object IconPacks {

    val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.gau.go.launcherex.theme",
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.teslacoilsw.launcher.THEME",
    )

    data class PackInfo(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

    fun installed(context: Context): List<PackInfo> {
        val pm = context.packageManager
        val seen = LinkedHashSet<String>()
        val packs = ArrayList<PackInfo>()
        for (action in THEME_ACTIONS) {
            val intent = Intent(action)
            val matches = try {
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            } catch (e: Exception) {
                emptyList()
            }
            for (ri in matches) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || !seen.add(pkg)) continue
                if (!hasAppFilter(pm, pkg)) continue
                val label = try {
                    ri.loadLabel(pm).toString()
                } catch (e: Exception) {
                    pkg
                }
                val icon = try {
                    ri.loadIcon(pm)
                } catch (e: Exception) {
                    null
                }
                packs.add(PackInfo(pkg, label, icon))
            }
        }
        return packs.sortedBy { it.label.lowercase() }
    }

    fun load(context: Context, packageName: String): LoadedIconPack? {
        if (packageName.isEmpty()) return null
        return try {
            val pm = context.packageManager
            val res = pm.getResourcesForApplication(packageName)
            val parsed = readFilter(res, packageName) ?: return null
            LoadedIconPack(packageName, parsed, res, context.resources)
        } catch (e: Exception) {
            Log.w(TAG, "Could not load icon pack $packageName", e)
            null
        }
    }

    fun labelOf(context: Context, packageName: String): String? {
        if (packageName.isEmpty()) return null
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun hasAppFilter(pm: PackageManager, packageName: String): Boolean = try {
        val res = pm.getResourcesForApplication(packageName)
        readFilter(res, packageName) != null
    } catch (e: Exception) {
        false
    }

    private fun readFilter(res: Resources, packageName: String): AppFilter.Parsed? {
        readAssets(res)?.let { return it }
        return readXmlResource(res, packageName)
    }

    private fun readAssets(res: Resources): AppFilter.Parsed? = try {
        res.assets.open("appfilter.xml").bufferedReader().use { AppFilter.parse(it.readText()) }
    } catch (e: Exception) {
        null
    }

    private fun readXmlResource(res: Resources, packageName: String): AppFilter.Parsed? {
        val id = res.getIdentifier("appfilter", "xml", packageName)
        if (id == 0) return null
        val parser = res.getXml(id)
        return try {
            parseXml(parser)
        } catch (e: Exception) {
            Log.w(TAG, "Bad appfilter.xml in $packageName", e)
            null
        } finally {
            parser.close()
        }
    }

    private fun parseXml(parser: XmlResourceParser): AppFilter.Parsed {
        val builder = AppFilter.Builder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val attrs = LinkedHashMap<String, String>()
                for (i in 0 until parser.attributeCount) {
                    attrs[parser.getAttributeName(i)] = parser.getAttributeValue(i)
                }
                AppFilter.acceptXmlTag(builder, parser.name, attrs)
            }
            event = parser.next()
        }
        return builder.build()
    }

    private const val TAG = "IconPacks"
}

class LoadedIconPack(
    val packageName: String,
    val filter: AppFilter.Parsed,
    private val packResources: Resources,
    private val hostResources: Resources,
) {
    private val drawableCache = HashMap<String, Drawable>()
    val hasCalendars: Boolean
        get() = filter.calendarPrefixByComponent.isNotEmpty() ||
            filter.calendarPrefixByPackage.isNotEmpty()

    fun resolve(entry: AppEntry, systemIcon: Drawable, dayOfMonth: Int = LocalDate.now().dayOfMonth): Drawable {
        mappedDrawable(entry, dayOfMonth)?.let { return it }
        if (!filter.hasComposition) return systemIcon
        return compose(entry.packageName, systemIcon) ?: systemIcon
    }

    private fun mappedDrawable(entry: AppEntry, dayOfMonth: Int): Drawable? {
        val prefix = filter.calendarPrefixByComponent[entry.componentKey]
            ?: filter.calendarPrefixByPackage[entry.packageName]
        if (prefix != null) {
            for (name in AppFilter.calendarDrawableNames(prefix, dayOfMonth)) {
                drawable(name)?.let { return it }
            }
        }
        val name = filter.byComponent[entry.componentKey] ?: filter.byPackage[entry.packageName]
        return name?.let { drawable(it) }
    }

    private fun drawable(name: String): Drawable? {
        drawableCache[name]?.let { cached ->
            return cached.constantState?.newDrawable(packResources)?.mutate() ?: cached
        }
        val drawableId = packResources.getIdentifier(name, "drawable", packageName)
        val id = if (drawableId != 0) drawableId
        else packResources.getIdentifier(name, "mipmap", packageName)
        if (id == 0) return null
        val loaded = try {
            packResources.getDrawable(id, null)
        } catch (e: Exception) {
            null
        } ?: return null
        drawableCache[name] = loaded
        return loaded.constantState?.newDrawable(packResources)?.mutate() ?: loaded
    }

    private fun compose(packageName: String, systemIcon: Drawable): Drawable? {
        val size = ICON_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (filter.iconBacks.isNotEmpty()) {
            val index = (packageName.hashCode() and Int.MAX_VALUE) % filter.iconBacks.size
            drawable(filter.iconBacks[index])?.let { drawFull(it, canvas, size) }
        }
        val icon = systemIcon.constantState?.newDrawable()?.mutate() ?: systemIcon.mutate()
        val scaled = (size * filter.scale).toInt().coerceIn(1, size)
        val inset = (size - scaled) / 2
        icon.setBounds(inset, inset, inset + scaled, inset + scaled)
        icon.draw(canvas)
        filter.iconMask?.let { name ->
            drawable(name)?.let { mask ->
                val maskBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                drawFull(mask, Canvas(maskBitmap), size)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                }
                canvas.drawBitmap(maskBitmap, 0f, 0f, paint)
                maskBitmap.recycle()
            }
        }
        filter.iconUpon?.let { name -> drawable(name)?.let { drawFull(it, canvas, size) } }
        return BitmapDrawable(hostResources, bitmap)
    }

    private fun drawFull(drawable: Drawable, canvas: Canvas, size: Int) {
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
    }

    companion object {
        private const val ICON_PX = 192
    }
}
