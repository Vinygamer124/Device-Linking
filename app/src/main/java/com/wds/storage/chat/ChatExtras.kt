package com.wds.storage.chat

import android.content.Context

object ChatExtras {
    const val VOICE = "\u2063v:"
    const val MAX_VOICE_CHARS = 62_000

    fun fits(body: String) = body.length <= if (body.startsWith(VOICE)) MAX_VOICE_CHARS else ChatManager.MAX_CHARS

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wds_avatar", Context.MODE_PRIVATE)
    fun avatar(ctx: Context, key: String): String = prefs(ctx).getString(key, "").orEmpty()
    fun setAvatar(ctx: Context, key: String, code: String) = prefs(ctx).edit().putString(key, code.take(16)).apply()
}
