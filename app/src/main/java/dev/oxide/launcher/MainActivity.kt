package dev.oxide.launcher

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.window.OnBackInvokedDispatcher
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.launcher_core.Entry

/** The HOME activity: a search box over the Rust core's ranked results. */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var repository: AppRepository
    private lateinit var adapter: SearchAdapter
    private lateinit var field: EditText
    private var entries: List<Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repository = AppRepository(this)
        field = findViewById(R.id.search)
        adapter = SearchAdapter(::onRowClick)

        findViewById<RecyclerView>(R.id.results).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            addItemDecoration(DividerItemDecoration(this@MainActivity, DividerItemDecoration.VERTICAL))
        }

        field.doAfterTextChanged { refresh() }
        field.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) {
                return@setOnEditorActionListener false
            }
            val first = adapter.currentList.firstOrNull()
                ?: return@setOnEditorActionListener false
            onRowClick(first)
            true
        }

        registerBackHandler()
        scope.launch { loadApps() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        resetQuery()
        field.requestFocus()
    }

    private fun registerBackHandler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { resetQuery() }
        }
    }

    /**
     * Back on API 32 and below lands here; API 33+ uses the callback registered
     * above. Back never leaves the HOME screen, it only clears the query, so
     * both paths must behave the same (minSdk is 29).
     */
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        resetQuery()
    }

    private fun resetQuery() {
        field.text.clear()
    }

    private suspend fun loadApps() {
        val apps = withContext(Dispatchers.IO) { repository.load() }
        entries = apps
        CoreHolder.core.setEntries(apps)
        refresh()
    }

    private fun refresh() {
        val query = field.text.toString()
        val rows = ArrayList<SearchRow>(entries.size + 1)
        for (hit in CoreHolder.core.search(query, LIMIT)) {
            entries.firstOrNull { it.id == hit.id }?.let { rows += SearchRow.App(it) }
        }
        if (query.isNotBlank()) {
            rows += SearchRow.WebSearch(query.trim())
        }
        adapter.submitList(rows)
    }

    private fun onRowClick(row: SearchRow) {
        when (row) {
            is SearchRow.App -> {
                if (repository.launch(row.entry.id)) {
                    CoreHolder.core.recordLaunch(row.entry.id)
                    field.text.clear()
                }
            }
            is SearchRow.WebSearch -> WebSearch.open(this, row.query)
        }
    }

    override fun onStop() {
        super.onStop()
        // Persistence fsyncs; never do that on the main thread.
        CoreHolder.flushAsync()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private companion object {
        const val LIMIT = 50u
    }
}
