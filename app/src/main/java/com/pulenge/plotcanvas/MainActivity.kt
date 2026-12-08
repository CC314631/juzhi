package com.pulenge.plotcanvas

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import com.pulenge.plotcanvas.editor.ProjectEditorViewModel
import com.pulenge.plotcanvas.exchange.AndroidJuzhiFileExchange
import com.pulenge.plotcanvas.exchange.JUZHI_MIME_TYPE
import com.pulenge.plotcanvas.home.ProjectApp
import com.pulenge.plotcanvas.home.ProjectHomeViewModel
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.ui.theme.PlotCanvasDemoTheme
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PlotCanvasApplication
        val initialProjectId = intent.getStringExtra(EXTRA_PROJECT_ID)?.let { runCatching { ProjectId(it) }.getOrNull() }
        val initialProjectRequestKey = initialProjectId?.let {
            val requestKey = intent.getStringExtra(EXTRA_PROJECT_REQUEST_KEY)
                ?: savedInstanceState?.getString(EXTRA_PROJECT_REQUEST_KEY)
                ?: UUID.randomUUID().toString()
            requestKey.also { key ->
                intent.putExtra(EXTRA_PROJECT_REQUEST_KEY, key)
            }
        }
        val home = ViewModelProvider(this, ProjectHomeViewModel.Factory(app, app.projectCatalogRepository))[ProjectHomeViewModel::class.java]
        setContent {
            PlotCanvasDemoTheme {
                ProjectApp(
                    homeViewModel = home,
                    initialProjectId = initialProjectId,
                    initialProjectRequestKey = initialProjectRequestKey,
                    editorFor = { projectId, owner ->
                        ViewModelProvider(owner, ProjectEditorViewModel.Factory(app, projectId, app.projectRepository, app.projectRecoveryService)).get("editor-" + projectId.value, ProjectEditorViewModel::class.java)
                    },
                    fileExchange = AndroidJuzhiFileExchange(this, app.projectRepository, app.projectExchangeRepository),
                    recoveryService = app.projectRecoveryService,
                    onShareUri = { uri ->
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = JUZHI_MIME_TYPE
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri("剧织项目", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, "分享剧织项目"))
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.putExtra(EXTRA_PROJECT_REQUEST_KEY, UUID.randomUUID().toString())
        setIntent(intent)
        recreate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(EXTRA_PROJECT_REQUEST_KEY, intent.getStringExtra(EXTRA_PROJECT_REQUEST_KEY))
        super.onSaveInstanceState(outState)
    }

    companion object {
        const val EXTRA_PROJECT_ID = "com.pulenge.plotcanvas.extra.PROJECT_ID"
        private const val EXTRA_PROJECT_REQUEST_KEY = "com.pulenge.plotcanvas.extra.PROJECT_REQUEST_KEY"
    }
}
