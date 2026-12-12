package com.clickambassador.sdk

import kotlinx.serialization.KSerializer

/**
 * One operation of the API as the OpenAPI document describes it. The constants are in [Operations].
 *
 * @property id the operation id, such as `campaigns.create`
 * @property serializer reads what the call returns
 * @property unwrap whether the call returns the `data` of the response and not the whole body
 * @property mutates whether it changes something; such calls carry an Idempotency-Key
 * @property idempotent whether repeating the same input lands on the same state
 * @property destructive whether it deletes or irreversibly ends something
 * @property moneyMovement whether it moves money (needs the `money:write` scope too)
 * @property dryRun whether it accepts [RequestOptions.dryRun]
 * @property public whether it needs no credentials
 * @property hasBody whether it takes a JSON body
 * @property csv whether it can also answer as CSV
 * @property audience `business`, `creator` or `any`
 * @property scopes the scopes the token must hold
 * @property pageParam the query parameter that moves through pages (`offset` or `page`), or null
 */
class Operation<T>(
    val id: String,
    val method: String,
    val path: String,
    val serializer: KSerializer<T>,
    val unwrap: Boolean,
    val mutates: Boolean,
    val idempotent: Boolean,
    val destructive: Boolean,
    val moneyMovement: Boolean,
    val dryRun: Boolean,
    val public: Boolean,
    val hasBody: Boolean,
    val csv: Boolean,
    val audience: String,
    val scopes: List<String>,
    val pathParams: List<String>,
    val queryParams: List<String>,
    val pageParam: String?,
) {
    override fun toString(): String = "$id ($method $path)"
}
