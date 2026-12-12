package com.example.network

import com.squareup.moshi.Json
import retrofit2.http.GET
import retrofit2.http.Path

data class ArchiveMetadataResponse(
  @Json(name = "metadata") val metadata: ArchiveItemMetadata? = null,
  @Json(name = "files") val files: List<ArchiveFileEntry>? = null,
)

data class ArchiveItemMetadata(
  @Json(name = "identifier") val identifier: String? = null,
  @Json(name = "title") val title: String? = null,
  @Json(name = "mediatype") val mediatype: String? = null,
  @Json(name = "licenseurl") val licenseUrl: String? = null,
)

data class ArchiveFileEntry(
  @Json(name = "name") val name: String? = null,
  @Json(name = "format") val format: String? = null,
  @Json(name = "size") val size: String? = null,
  @Json(name = "length") val length: String? = null,
  @Json(name = "height") val height: String? = null,
  @Json(name = "width") val width: String? = null,
)

interface InternetArchiveApi {
  @GET("metadata/{identifier}")
  suspend fun getMetadata(@Path("identifier") identifier: String): ArchiveMetadataResponse
}
