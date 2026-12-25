package com.example.di

import android.content.Context
import com.example.data.local.PulseDeckDatabase
import com.example.data.local.PulseDeckRepository
import com.example.data.remote.NetworkTools
import okhttp3.OkHttpClient

class AppContainer(context: Context) {
    private val database: PulseDeckDatabase = PulseDeckDatabase.getInstance(context)

    val repository: PulseDeckRepository = PulseDeckRepository(
        pcDao = database.pcProfileDao(),
        presetDao = database.controlPresetDao(),
        sessionLogDao = database.sessionLogDao()
    )

    val okHttpClient: OkHttpClient = OkHttpClient.Builder().build()

    val networkTools: NetworkTools = NetworkTools(context.applicationContext)
}
