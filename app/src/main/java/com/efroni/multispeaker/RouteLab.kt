package com.efroni.multispeaker

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.os.Build

/** ניסוי: האם אנדרואיד מאפשר לאפליקציה לקרוא/לשנות עוצמה לכל נתיב שמע (רמקול) בנפרד, למשל תחת Dual Audio. */
object RouteLab {
    data class R(val info: MediaRoute2Info, val name: String, val vol: Int, val max: Int)

    fun routes(ctx: Context): Pair<List<R>, String> {
        if (Build.VERSION.SDK_INT < 34) return emptyList<R>() to "נדרש אנדרואיד 14 ומעלה"
        return try {
            val mr = MediaRouter2.getInstance(ctx)
            val sel = mr.systemController.selectedRoutes
            val all = (sel + mr.routes).distinctBy { it.id }
            all.map { R(it, it.name.toString(), it.volume, it.volumeMax) } to
                "נבחרו במערכת: ${sel.joinToString { it.name }}"
        } catch (e: Throwable) { emptyList<R>() to "שגיאה בקריאת נתיבים: ${e.javaClass.simpleName}: ${e.message}" }
    }

    /** מנסה להגדיר עוצמה לנתיב אחד. מחזיר תיאור התוצאה (כולל שגיאת הרשאה אם יש). */
    fun setVolume(ctx: Context, route: MediaRoute2Info, v: Int): String {
        return try {
            val ctl = MediaRouter2.getInstance(ctx).systemController
            val m = ctl.javaClass.getMethod("setRouteVolume", MediaRoute2Info::class.java, Int::class.javaPrimitiveType)
            m.invoke(ctl, route, v)
            "נשלח: ${route.name} ← $v"
        } catch (e: NoSuchMethodException) { "אין API ציבורי לשינוי עוצמה לנתיב בודד במכשיר הזה"
        } catch (e: java.lang.reflect.InvocationTargetException) { "המערכת סירבה: ${e.targetException?.javaClass?.simpleName}: ${e.targetException?.message}"
        } catch (e: Throwable) { "נכשל: ${e.javaClass.simpleName}: ${e.message}" }
    }
}
