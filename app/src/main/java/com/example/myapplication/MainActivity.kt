package com.example.myapplication

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.myapplication.analysis.sync.ForegroundSyncCoordinatorProvider
import com.example.myapplication.data.local.room.WorkspaceRepositoryProvider
import com.example.myapplication.ui.workspace.MathWorkspaceViewModelFactory

class MainActivity : ComponentActivity() {
    private val workspaceRepository by lazy {
        WorkspaceRepositoryProvider.create(applicationContext)
    }

    // The existing v1 FastAPI endpoint has no user authorization. Do not enable upload in release.
    private val foregroundSync by lazy {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            ForegroundSyncCoordinatorProvider.get(workspaceRepository)
        } else {
            null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val viewModelFactory = MathWorkspaceViewModelFactory(workspaceRepository)
        setContent {
            MathWorkspaceScreen(viewModelFactory, foregroundSync)
        }
    }

    override fun onStart() {
        super.onStart()
        foregroundSync?.start()
    }

    override fun onStop() {
        foregroundSync?.stop()
        super.onStop()
    }
}
