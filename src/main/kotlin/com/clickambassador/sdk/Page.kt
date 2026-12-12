package com.clickambassador.sdk

import kotlinx.serialization.Serializable

/** One page of a list: the items and where the page sits in the whole list. */
interface Paged<out T> {
    val data: List<T>
    val pagination: PageInfo
}

/** One page of a list. */
@Serializable
data class Page<T>(
    override val data: List<T>,
    override val pagination: PageInfo,
) : Paged<T>

/**
 * Where a page sits in its list. Lists paged by offset fill [limit] and [offset] with either [total] or [hasMore];
 * lists paged by number fill [page], [pageSize] and [hasMore]. The others are null.
 */
@Serializable
data class PageInfo(
    val limit: Long? = null,
    val offset: Long? = null,
    val total: Long? = null,
    val hasMore: Boolean? = null,
    val page: Long? = null,
    val pageSize: Long? = null,
)
