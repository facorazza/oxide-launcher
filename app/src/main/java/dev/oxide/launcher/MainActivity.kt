package dev.oxide.launcher

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.ContactsContract
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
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
import uniffi.launcher_core.Kind

/** The HOME activity: a search box over the Rust core's ranked results. */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var repository: AppRepository
    private lateinit var contacts: ContactsProvider
    private lateinit var adapter: SearchAdapter
    private lateinit var results: RecyclerView
    private lateinit var favouriteAdapter: FavouriteAdapter
    private lateinit var favourites: RecyclerView
    private lateinit var icons: IconLoader
    private lateinit var settings: Settings
    private lateinit var field: EditText
    private var entries: List<Entry> = emptyList()
    private var favouriteIds: Set<String> = emptySet()
    private var webSearchAvailable = false
    private var initialLoadDone = false
    private var contactsLoaded = false
    private var observingContacts = false

    private val reloadHandler = Handler(Looper.getMainLooper())
    private val reload = Runnable { scope.launch { loadApps() } }

    /** Contact edits, inserts and deletes; debounced like the app callbacks. */
    private val contactObserver = object : ContentObserver(reloadHandler) {
        override fun onChange(selfChange: Boolean) = scheduleReload()
    }

    /**
     * Installs, uninstalls and updates. Debounced: one user action can fire
     * several callbacks, and a reload re-enumerates every profile.
     */
    private val appsCallback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = scheduleReload()
        override fun onPackageRemoved(packageName: String, user: UserHandle) = scheduleReload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = scheduleReload()
        override fun onPackagesAvailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean,
        ) = scheduleReload()

        override fun onPackagesUnavailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean,
        ) = scheduleReload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Target SDK 35 only enforces edge-to-edge on Android 15+. Ask for it
        // explicitly so the manual inset handling below is correct on 13/14 too.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        repository = AppRepository(this)
        contacts = ContactsProvider(this)
        icons = IconLoader(repository, launcherIconSize())
        settings = Settings(this)
        field = findViewById(R.id.search)
        adapter = SearchAdapter(icons, ::onRowClick, ::onRowLongClick)
        favouriteAdapter = FavouriteAdapter(icons, ::launchApp, ::showFavouriteDialog)
        webSearchAvailable = WebSearch.available(this)

        findViewById<View>(R.id.settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        results = findViewById<RecyclerView>(R.id.results).apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply {
                // Search results stack upward from the box, so the best match
                // sits nearest the thumb. The empty query is a normal app list
                // instead; [refresh] switches the direction.
                reverseLayout = true
            }
            adapter = this@MainActivity.adapter
            addItemDecoration(DividerItemDecoration(this@MainActivity, DividerItemDecoration.VERTICAL))
            // Results change on every keystroke; animating each diff makes the
            // list lag behind the query and shifts rows mid-flight.
            itemAnimator = null
        }

        favourites = findViewById<RecyclerView>(R.id.favourites).apply {
            layoutManager =
                LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            adapter = this@MainActivity.favouriteAdapter
            itemAnimator = null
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
        applySystemBarInsets()
        // Arrive on the app list, not on half a screen of keyboard: the box
        // keeps focus (hardware keyboards and type-to-search still work) but
        // the IME opens when the box is tapped. The window stays edge-to-edge
        // and the IME inset lifts the search box, so do not let the system
        // resize or pan it. setSoftInputMode replaces the whole mode, so keep
        // this explicit and mirror adjustNothing in the manifest.
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
        )
        field.requestFocus()

        // Fresh start only, so rotating does not re-prompt for the HOME role.
        if (savedInstanceState == null) requestHomeRole()

        repository.observe(appsCallback, reloadHandler)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        resetQuery()
        field.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        // The settings screen can toggle features or change the search URL.
        webSearchAvailable = WebSearch.available(this)
        if (!initialLoadDone || wantsContacts() != contactsLoaded) {
            // First resume, or contacts were just enabled/revoked: the index
            // changes, so re-enumerate. Otherwise the loaded index still holds.
            initialLoadDone = true
            scope.launch { loadApps() }
        } else {
            refresh()
        }
    }

    private fun registerBackHandler() {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
        ) { resetQuery() }
    }

    /**
     * The window is edge-to-edge on targetSdk 35, so inset the content below the
     * status bar and above the navigation bar ourselves. The search box lives at
     * the bottom, so the keyboard inset has to lift it too: the window is not
     * resized by the IME (adjustNothing), so the inset is the only mechanism.
     */
    private fun applySystemBarInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun resetQuery() {
        field.text.clear()
    }

    /** Ask once per fresh start; the intent is a no-op when the role is held. */
    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java) ?: return
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            return
        }
        // Must be a result-bearing launch: the permission controller learns the
        // requesting package from Activity.getCallingPackage(), which is null
        // for a plain startActivity(), and it then silently ignores the request.
        @Suppress("DEPRECATION")
        runCatching {
            startActivityForResult(
                roles.createRequestRoleIntent(RoleManager.ROLE_HOME),
                REQUEST_HOME_ROLE,
            )
        }
    }

    private fun scheduleReload() {
        reloadHandler.removeCallbacks(reload)
        reloadHandler.postDelayed(reload, RELOAD_DEBOUNCE_MS)
    }

    private suspend fun loadApps() {
        val apps = withContext(Dispatchers.IO) { repository.load() }
        val includeContacts = wantsContacts()
        val people = if (includeContacts) {
            withContext(Dispatchers.IO) { contacts.load() }
        } else {
            emptyList()
        }
        entries = apps + people
        CoreHolder.core.setEntries(entries)
        favouriteIds = CoreHolder.core.favourites().toSet()
        contactsLoaded = includeContacts
        syncContactObserver(includeContacts)
        refresh()
    }

    /** Contacts contribute only while the setting is on and the permission is held. */
    private fun wantsContacts(): Boolean =
        settings.contactsEnabled &&
            checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private fun syncContactObserver(enabled: Boolean) {
        if (enabled == observingContacts) return
        observingContacts = enabled
        if (enabled) {
            contentResolver.registerContentObserver(
                ContactsContract.Contacts.CONTENT_URI,
                true,
                contactObserver,
            )
        } else {
            contentResolver.unregisterContentObserver(contactObserver)
        }
    }

    private fun refresh() {
        val query = field.text.toString()
        val rows = ArrayList<SearchRow>(entries.size + 2)
        if (settings.calculatorEnabled) {
            CoreHolder.core.calculate(query)?.let { rows += SearchRow.Calc(query.trim(), it) }
        }
        // The empty query is the app list, so it must not be capped. A typed
        // query only needs the best matches.
        val limit = if (query.isBlank()) entries.size.toUInt() else LIMIT
        for (hit in CoreHolder.core.search(query, limit)) {
            val entry = entries.firstOrNull { it.id == hit.id } ?: continue
            rows += when (entry.kind) {
                Kind.CONTACT -> SearchRow.Contact(entry)
                else -> SearchRow.App(entry)
            }
        }
        if (webSearchAvailable && settings.webSearchEnabled && query.isNotBlank()) {
            rows += SearchRow.WebSearch(query.trim())
        }
        // Pinned apps are the home dock: they hold their slot above the box
        // only while the list is the full app list, not while searching.
        val pinned = if (query.isBlank()) favouriteEntries() else emptyList()
        favouriteAdapter.submitList(pinned)
        favourites.visibility = if (pinned.isEmpty()) View.GONE else View.VISIBLE
        // An app list reads top-to-bottom; ranked search results stack upward
        // so the best hit stays next to the search box and the thumb.
        val stacked = query.isNotBlank()
        val manager = results.layoutManager as LinearLayoutManager
        val flipped = manager.reverseLayout != stacked
        manager.reverseLayout = stacked
        // Scroll after the diff is committed, or the old list's position wins.
        adapter.submitList(rows) {
            if (flipped) results.scrollToPosition(0)
        }
    }

    /** The pinned apps, in the order the carousel shows them. */
    private fun favouriteEntries(): List<Entry> =
        entries
            .filter { it.kind != Kind.CONTACT && it.id in favouriteIds }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

    private fun onRowLongClick(row: SearchRow) {
        if (row is SearchRow.App) showFavouriteDialog(row.entry)
    }

    /** Pin or unpin [entry]; the dialog is the only way to change the set. */
    private fun showFavouriteDialog(entry: Entry) {
        val pinned = entry.id in favouriteIds
        AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setPositiveButton(
                if (pinned) R.string.remove_favourite else R.string.add_favourite,
            ) { _, _ ->
                CoreHolder.core.setFavourite(entry.id, !pinned)
                favouriteIds = CoreHolder.core.favourites().toSet()
                CoreHolder.flushAsync()
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun launchApp(entry: Entry) {
        if (repository.launch(entry.id)) {
            CoreHolder.core.recordLaunch(entry.id)
            resetQuery()
        }
    }

    private fun onRowClick(row: SearchRow) {
        when (row) {
            is SearchRow.App -> launchApp(row.entry)
            is SearchRow.Calc -> {
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), row.result))
                Toast.makeText(this, getString(R.string.calc_copied, row.result), Toast.LENGTH_SHORT)
                    .show()
            }
            is SearchRow.Contact -> {
                // Contact opens are not recorded: their ids stay out of the
                // history file (plan.md section 4).
                if (contacts.open(row.entry.id)) resetQuery()
            }
            is SearchRow.WebSearch -> {
                if (!WebSearch.open(this, row.query, settings.searchUrl)) {
                    Toast.makeText(this, R.string.search_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun launcherIconSize(): Int {
        val activityManager = getSystemService(ActivityManager::class.java)
        return activityManager?.launcherLargeIconSize
            ?: resources.getDimensionPixelSize(android.R.dimen.app_icon_size)
    }

    override fun onStop() {
        super.onStop()
        // Persistence fsyncs; never do that on the main thread.
        CoreHolder.flushAsync()
    }

    override fun onDestroy() {
        repository.stopObserving(appsCallback)
        syncContactObserver(false)
        reloadHandler.removeCallbacks(reload)
        icons.close()
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val LIMIT = 50u
        const val RELOAD_DEBOUNCE_MS = 300L
        const val REQUEST_HOME_ROLE = 1
    }
}
