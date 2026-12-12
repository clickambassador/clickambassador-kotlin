package com.clickambassador.sdk

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The input of one operation: its query parameters and JSON body. The generated classes in
 * `com.clickambassador.sdk.params` extend this with one property per field, set in the lambda each method takes:
 *
 * ```
 * client.campaigns.list { status = "active"; limit = 50 }
 * ```
 *
 * A property that was never set is not sent; a nullable one set to null is sent as null (which clears the field
 * where the API allows). Reading a property that was never set throws.
 */
abstract class Params {
    @PublishedApi
    internal val queryFields: MutableMap<String, JsonElement> = LinkedHashMap()

    @PublishedApi
    internal val bodyFields: MutableMap<String, JsonElement> = LinkedHashMap()

    internal var raw: JsonElement? = null

    /** The names of the fields the API requires. */
    protected open val required: List<String> = emptyList()

    internal fun check() {
        required.firstOrNull { it !in queryFields && it !in bodyFields }?.let {
            throw IllegalArgumentException("${this::class.simpleName} needs $it")
        }
    }

    internal fun bodyJson(): JsonElement = raw ?: JsonObject(bodyFields)

    protected inline fun <reified T> query(name: String): ReadWriteProperty<Params, T> = Field(queryFields, name, serializer<T>())

    protected inline fun <reified T> body(name: String): ReadWriteProperty<Params, T> = Field(bodyFields, name, serializer<T>())

    protected fun rawBody(): ReadWriteProperty<Params, JsonElement> =
        object : ReadWriteProperty<Params, JsonElement> {
            override fun getValue(
                thisRef: Params,
                property: KProperty<*>,
            ): JsonElement = raw ?: throw NoSuchElementException("body is not set")

            override fun setValue(
                thisRef: Params,
                property: KProperty<*>,
                value: JsonElement,
            ) {
                raw = value
            }
        }

    @PublishedApi
    internal class Field<T>(
        private val fields: MutableMap<String, JsonElement>,
        private val name: String,
        private val serializer: KSerializer<T>,
    ) : ReadWriteProperty<Params, T> {
        override fun getValue(
            thisRef: Params,
            property: KProperty<*>,
        ): T = FIELD_JSON.decodeFromJsonElement(serializer, fields[name] ?: throw NoSuchElementException("$name is not set"))

        override fun setValue(
            thisRef: Params,
            property: KProperty<*>,
            value: T,
        ) {
            fields[name] = FIELD_JSON.encodeToJsonElement(serializer, value)
        }
    }

    private companion object {
        // Nested input objects leave out what was not given.
        val FIELD_JSON = Json { explicitNulls = false }
    }
}
