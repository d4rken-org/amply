package eu.darken.amply.common.ca

import android.content.Context

/**
 * Context aware string
 */
interface CaString {
    fun get(context: Context): String

    fun isEmpty(context: Context): Boolean = this == EMPTY || get(context).isEmpty()

    companion object {
        val EMPTY: CaString = object : CaString {
            override fun get(context: Context): String = ""
        }
    }
}

fun caString(provider: Context.(Context) -> String): CaString = object : CaString {
    override fun get(context: Context): String = provider(context, context)
}

fun caString(direct: String): CaString = object : CaString {
    override fun get(context: Context): String = direct
    override fun toString(): String = "CaString(\"$direct\")"
}

fun String.toCaString(): CaString = caString(this)

fun Int.toCaString(): CaString = caString { getString(this@toCaString) }

fun Int.toCaString(vararg args: Any?): CaString = caString { it.getString(this@toCaString, *args) }

fun Pair<Int, Array<out Any?>>.toCaString() = caString {
    val (res, args) = this@toCaString
    it.getString(res, *args)
}
