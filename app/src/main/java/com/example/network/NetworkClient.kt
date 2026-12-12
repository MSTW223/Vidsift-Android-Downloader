package com.example.network

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object NetworkClient {
  const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

  const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

  val cookieJar: WebViewCookieJar by lazy { WebViewCookieJar() }

  val okHttpClient: OkHttpClient by lazy {
    val logging =
      HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Cookie")
        redactHeader("Set-Cookie")
        redactHeader("Authorization")
      }
    OkHttpClient.Builder()
      .cookieJar(cookieJar)
      .connectTimeout(20, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .writeTimeout(45, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .addInterceptor { chain ->
        val original = chain.request()
        val builder = original.newBuilder()
        if (original.header("User-Agent") == null) {
          builder.header("User-Agent", USER_AGENT)
        }
        if (original.header("Accept-Language") == null) {
          builder.header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
        }
        chain.proceed(builder.build())
      }
      .addInterceptor(logging)
      .build()
  }

  val moshi: Moshi by lazy {
    Moshi.Builder()
      .add(KotlinJsonAdapterFactory())
      .build()
  }

  val archiveApi: InternetArchiveApi by lazy {
    Retrofit.Builder()
      .baseUrl("https://archive.org/")
      .client(okHttpClient)
      .addConverterFactory(MoshiConverterFactory.create(moshi))
      .build()
      .create(InternetArchiveApi::class.java)
  }
}
