package com.clickambassador.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Calls every operation of the vendored OpenAPI document against a mock that answers with a sample built from the
 * operation's response schema, and checks the generated code sends the right request and loses nothing of the
 * answer: once with every field present, once with only the required ones and nulls where allowed.
 */
class SpecConformanceTest {
    private val spec = Json.parseToJsonElement(File("openapi/openapi.json").readText()).jsonObject
    private val json = Json { explicitNulls = false }

    @Test
    fun generatedFromTheVendoredDocument() {
        assertEquals(spec.obj("info").str("version"), Operations.API_VERSION)
        assertEquals(spec.obj("paths").values.sumOf { it.jsonObject.size }, Operations.all.size)
    }

    @Test
    fun everyOperationWithEveryField() = runAll(full = true)

    @Test
    fun everyOperationWithRequiredFieldsOnly() = runAll(full = false)

    private fun runAll(full: Boolean) {
        var answer: JsonElement = JsonNull
        MockApi { MockApi.Answer(200, answer.toString()) }.use { api ->
            api.client("ca_org_test").use { client ->
                for ((path, item) in spec.obj("paths")) {
                    for ((method, o) in item.jsonObject) {
                        check(client, api, path, method, o.jsonObject, full) { answer = it }
                    }
                }
                assertTrue(api.calls.size > 200)
            }
        }
    }

    @Suppress("LongParameterList")
    private fun check(
        client: ClickAmbassador,
        api: MockApi,
        path: String,
        method: String,
        o: JsonObject,
        full: Boolean,
        answerWith: (JsonElement) -> Unit,
    ) {
        val op = Operations[o.str("operationId")]
        assertEquals(method.uppercase(), op.method, op.id)
        assertEquals(path, op.path, op.id)

        val params = LinkedHashMap<String, Any?>()
        op.pathParams.forEach { params[it] = "id-of-$it" }
        o["parameters"]?.jsonArray?.map { it.jsonObject }?.forEach { p ->
            if (p["in"]?.jsonPrimitive?.content == "query" && (full || p["required"]?.jsonPrimitive?.boolean == true)) {
                params[p.str("name")] = sample(p.obj("schema"), true)
            }
        }
        val body =
            o["requestBody"]
                ?.jsonObject
                ?.obj("content")
                ?.obj("application/json")
                ?.obj("schema")
                ?.let { sample(it, full) }
        body?.jsonObject?.let { params.putAll(it) }
        val response =
            o
                .obj("responses")
                .entries
                .first { it.key.startsWith("2") }
                .value.jsonObject
                .obj("content")
                .obj("application/json")
                .obj("schema")
                .let { sample(it, full) }
        answerWith(response)

        val result = runBlocking { client.request(op, params) }

        val call = api.calls.last()
        assertEquals(op.method, call.method, op.id)
        assertEquals(op.pathParams.fold(op.path) { p, name -> p.replace("{$name}", "id-of-$name") }, call.path, op.id)
        assertEquals("Bearer ca_org_test", call.header("Authorization"), op.id)
        assertEquals(op.mutates, call.header("Idempotency-Key") != null, op.id)
        assertEquals(o.obj("x-ca-flags")["mutates"]!!.jsonPrimitive.boolean, op.mutates, op.id)
        assertEquals(o["x-ca-dry-run"]!!.jsonPrimitive.boolean, op.dryRun, op.id)
        if (body != null) assertEquals(body, Json.parseToJsonElement(call.body), "${op.id} body")

        val expected = stripNulls(if (op.unwrap) response.jsonObject["data"]!! else response)

        @Suppress("UNCHECKED_CAST")
        val actual = json.encodeToJsonElement(op.serializer as KSerializer<Any?>, result)
        assertEquals(expected, stripNulls(actual), "${op.id} answer")
    }

    /** A value that fits the schema: everything when full, else only what is required and null where allowed. */
    private fun sample(
        schema: JsonObject,
        full: Boolean,
    ): JsonElement {
        schema["\$ref"]?.let { ref ->
            val target =
                ref.jsonPrimitive.content
                    .removePrefix("#/")
                    .split("/")
                    .fold(spec) { node, key -> node.obj(key) }
            return sample(target, full)
        }
        (schema["anyOf"] ?: schema["oneOf"])?.jsonArray?.map { it.jsonObject }?.let { variants ->
            val nullable = variants.any { it["type"] == JsonPrimitive("null") }
            if (nullable && !full) return JsonNull
            return sample(variants.first { it["type"] != JsonPrimitive("null") }, full)
        }
        schema["const"]?.let { return it }
        schema["enum"]?.let { return it.jsonArray.first() }
        val types =
            (schema["type"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: listOfNotNull(schema["type"]?.jsonPrimitive?.content)
        if ("null" in types && !full) return JsonNull
        return when (types.firstOrNull { it != "null" }) {
            "string" -> JsonPrimitive(if (schema["format"] == JsonPrimitive("date-time")) "2026-01-02T03:04:05.000Z" else "text")
            "integer" -> JsonPrimitive(7)
            "number" -> JsonPrimitive(1.5)
            "boolean" -> JsonPrimitive(true)
            "array" -> JsonArray(if (full) listOf(sample(schema["items"] as? JsonObject ?: JsonObject(emptyMap()), true)) else emptyList())
            "object" -> {
                val required = schema["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                val fields = LinkedHashMap<String, JsonElement>()
                schema["properties"]?.jsonObject?.forEach { (name, s) ->
                    if (full || name in required) fields[name] = sample(s.jsonObject, full)
                }
                val extra = schema["additionalProperties"] as? JsonObject
                if (full && extra != null) {
                    val key =
                        (schema["propertyNames"] as? JsonObject)
                            ?.get("enum")
                            ?.jsonArray
                            ?.first()
                            ?.jsonPrimitive
                            ?.content
                    fields[key ?: "key"] = sample(extra, true)
                }
                JsonObject(fields)
            }
            else -> JsonPrimitive("anything")
        }
    }

    private fun stripNulls(node: JsonElement): JsonElement =
        when (node) {
            is JsonObject -> JsonObject(node.filterValues { it !is JsonNull }.mapValues { stripNulls(it.value) })
            is JsonArray -> JsonArray(node.map { stripNulls(it) })
            else -> node
        }

    private fun JsonObject.obj(name: String): JsonObject = getValue(name).jsonObject

    private fun JsonObject.str(name: String): String = getValue(name).jsonPrimitive.content
}
