@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package train.core

import kotlin.js.JsModule

/** Загружает правила IANA до первого обращения kotlinx-datetime к именованному поясу. */
@JsModule("@js-joda/timezone")
private external object JsJodaTimeZoneModule

@Suppress("unused")
private val timeZoneDatabase = JsJodaTimeZoneModule
