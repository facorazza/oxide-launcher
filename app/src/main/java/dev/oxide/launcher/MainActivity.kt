package dev.oxide.launcher

import android.Manifest
import android.annotation.SuppressLint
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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.ContactsContract
import android.util.TypedValue
import android.view.DragEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.core.content.ContextCompat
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
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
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
    private lateinit var favouriteHint: View
    private lateinit var icons: IconLoader
    private lateinit var settings: Settings
    private lateinit var field: EditText
    private lateinit var clock: TextView
    private var entries: List<Entry> = emptyList()
    private var entriesById: Map<String, Entry> = emptyMap()
    private var favouriteIds: List<String> = emptyList()
    internal var favouriteDialog: AlertDialog? = null
        private set
    private var draggedFavourite: Entry? = null
    private var draggedFavouriteView: View? = null
    private var draggingOutside = false
    private var webSearchAvailable = false
    private var initialLoadDone = false
    private var contactsLoaded = false
    private var observingContacts = false

    private val reloadHandler = Handler(Looper.getMainLooper())
    private val reload = Runnable { scope.launch { loadApps() } }

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, CLOCK_TICK_MS)
        }
    }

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
        // Edge-to-edge is enforced from Android 15 for targetSdk 35 and up. Ask
        // for it explicitly so the manual inset handling below is correct on
        // 10 through 16 too.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        repository = AppRepository(this)
        contacts = ContactsProvider(this)
        icons = IconLoader(repository, launcherIconSize())
        settings = Settings(this)
        field = findViewById(R.id.search)
        clock = findViewById(R.id.clock)
        adapter = SearchAdapter(icons, ::onRowClick, ::onRowLongClick)
        favouriteAdapter = FavouriteAdapter(icons, ::launchApp, ::startFavouriteDrag)
        favouriteHint = findViewById(R.id.favourite_hint)
        findViewById<View>(R.id.root).setOnDragListener { _, event -> onFavouriteDrag(event) }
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
        // the IME opens when the box is tapped. From API 30 the window stays
        // edge-to-edge and the IME inset lifts the search box, so do not let
        // the system resize or pan it. Below 30 androidx reports the IME inset
        // only when the window is allowed to resize, so ask for adjustResize
        // there; the same inset listener then lifts the box above the keyboard.
        // setSoftInputMode replaces the whole mode, so keep this explicit and
        // mirror adjustNothing in the manifest for the API 30+ path.
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or softInputAdjust(),
        )
        field.requestFocus()
        clockHandler.post(clockTick)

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { resetQuery() }
        }
    }

    /**
     * Back before API 33 has no [OnBackInvokedDispatcher]. Treat it as "go
     * home": clear the query and stay, never finish the launcher. Lint only
     * sees the deprecated override; the API 33+ path is registered above.
     */
    @SuppressLint("GestureBackNavigation")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        resetQuery()
    }

    /**
     * The window is edge-to-edge, so inset the content below the status bar and
     * above the navigation bar ourselves. The search box lives at the bottom,
     * so the keyboard inset has to lift it too: from API 30 the window is not
     * resized by the IME (adjustNothing), and below 30 the resize surfaces the
     * IME inset instead. Either way the inset is what moves the box.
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

    /**
     * From API 30 the IME inset lifts the box and the window must not resize;
     * below 30 androidx only reports the IME inset when the window may resize.
     * `adjustResize` is deprecated from API 30, so it is only used on the old
     * path.
     */
    @Suppress("DEPRECATION")
    private fun softInputAdjust(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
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
        entriesById = entries.associateBy { it.id }
        CoreHolder.core.setEntries(entries)
        favouriteIds = CoreHolder.core.favourites()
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
        val searching = query.isNotBlank()
        val rows = ArrayList<SearchRow>(if (searching) LIMIT.toInt() + 2 else 0)
        if (searching) {
            // A typed address is a destination, not a search: show it first
            // (nearest the thumb) and skip the search-engine row.
            val direct = SearchUrl.directLink(query.trim())
            if (direct != null && webSearchAvailable) {
                rows += SearchRow.OpenUrl(direct)
            }
            if (settings.calculatorEnabled) {
                CoreHolder.core.calculate(query)?.let { rows += SearchRow.Calc(query.trim(), it) }
            }
            // Typing is the only way to browse the app list.
            for (hit in CoreHolder.core.search(query, LIMIT)) {
                val entry = entries.firstOrNull { it.id == hit.id } ?: continue
                rows += when (entry.kind) {
                    Kind.CONTACT -> SearchRow.Contact(entry)
                    else -> SearchRow.App(entry)
                }
            }
            if (direct == null && webSearchAvailable && settings.webSearchEnabled) {
                rows += SearchRow.WebSearch(query.trim())
            }
        }
        updateClock()
        // Pinned apps are a home dock: hidden while searching unless the
        // setting keeps them within reach of the thumb.
        val showPins = !searching || settings.showFavouritesWhileSearching
        val pinned = if (showPins) favouriteEntries() else emptyList()
        favouriteAdapter.submit(pinned)
        favourites.visibility = if (pinned.isEmpty()) View.GONE else View.VISIBLE
        // The thumb is on the outside edge of the hand holding the phone, so a
        // right-handed carousel starts at the right and fills leftwards.
        (favourites.layoutManager as LinearLayoutManager).reverseLayout =
            settings.rightHanded
        // Ranked results stack upward so the best hit stays next to the thumb.
        val stacked = searching
        val manager = results.layoutManager as LinearLayoutManager
        manager.reverseLayout = stacked
        // Anchor after the diff is committed: a layout that ran while the
        // direction changed can otherwise leave the best hit out of reach.
        adapter.submitList(rows) { results.scrollToPosition(0) }
    }

    private fun updateClock() {
        val show = settings.clockEnabled && field.text.isBlank()
        clock.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.clockTextSize.sp.toFloat())
        clock.setTextColor(ContextCompat.getColor(this, settings.clockColour.colorRes))

        val now = LocalDateTime.now()
        val time = DateTimeFormatter.ofPattern(
            when {
                settings.clock24Hour && settings.clockShowSeconds -> "HH:mm:ss"
                settings.clock24Hour -> "HH:mm"
                settings.clockShowSeconds -> "h:mm:ss a"
                else -> "h:mm a"
            },
            Locale.getDefault(),
        ).format(now)
        clock.text = if (settings.clockShowDate) {
            val date = DateFormat.getDateInstance(
                settings.clockDateStyle.style,
                Locale.getDefault(),
            ).format(Date())
            "$time\n$date"
        } else {
            time
        }
    }

    /**
     * The pinned apps: the store's dragged order, or by usage when the setting
     * is on. Usage ranking comes from the empty-query search, not from the
     * current results, so a carousel left visible during a search keeps its
     * home order and still shows pins the query does not match.
     */
    private fun favouriteEntries(): List<Entry> {
        val pinned = favouriteIds
            .mapNotNull { entriesById[it] }
            .filter { it.kind != Kind.CONTACT }
        if (pinned.isEmpty() || !settings.favouritesByUsage) return pinned
        val pinnedIds = pinned.mapTo(HashSet()) { it.id }
        return CoreHolder.core.search("", entries.size.toUInt())
            .mapNotNull { hit -> entriesById[hit.id] }
            .filter { it.id in pinnedIds }
    }

    /**
     * Long-press on a pinned icon picks it up. While the finger is over the
     * carousel, rows move under it; outside it, the drop removes the pin.
     */
    private fun startFavouriteDrag(entry: Entry, view: View) {
        if (draggedFavourite != null) return
        if (settings.favouritesByUsage) {
            Toast.makeText(this, R.string.favourite_reorder_locked, Toast.LENGTH_SHORT).show()
            return
        }
        val clip = ClipData(
            FAVOURITE_DRAG_LABEL,
            arrayOf(FAVOURITE_DRAG_MIME),
            ClipData.Item(entry.id),
        )
        if (!view.startDragAndDrop(clip, View.DragShadowBuilder(view), null, 0)) return
        draggedFavourite = entry
        draggedFavouriteView = view
        draggingOutside = false
        view.alpha = 0.35f
    }

    private fun onFavouriteDrag(event: DragEvent): Boolean {
        val dragged = draggedFavourite ?: return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED ->
                return event.clipDescription.hasMimeType(FAVOURITE_DRAG_MIME)
            DragEvent.ACTION_DRAG_ENDED -> {
                finishFavouriteDrag()
                return true
            }
        }

        val outside = !withinCarousel(event.x, event.y)
        if (outside != draggingOutside) {
            draggingOutside = outside
            favouriteHint.visibility = if (outside) View.VISIBLE else View.GONE
        }
        if (!outside) {
            val from = favouriteAdapter.indexOf(dragged.id)
            val child = favourites.findChildViewUnder(
                event.x - favourites.left,
                event.y - favourites.top,
            )
            val to = child?.let { favourites.getChildAdapterPosition(it) }
                ?: RecyclerView.NO_POSITION
            if (from != -1 && to != RecyclerView.NO_POSITION && to != from) {
                favouriteAdapter.move(from, to)
            }
        }
        return true
    }

    /** Generous vertical slack: a horizontal reorder must not unpin. */
    private fun withinCarousel(x: Float, y: Float): Boolean {
        val slop = DRAG_SLOP_DP * resources.displayMetrics.density
        return x >= favourites.left && x <= favourites.right &&
            y >= favourites.top - slop && y <= favourites.bottom + slop
    }

    private fun finishFavouriteDrag() {
        val entry = draggedFavourite ?: return
        draggedFavourite = null
        draggedFavouriteView?.alpha = 1f
        draggedFavouriteView = null
        favouriteHint.visibility = View.GONE
        val remove = draggingOutside
        draggingOutside = false

        if (remove) {
            CoreHolder.core.setFavourite(entry.id, false)
        } else {
            CoreHolder.core.reorderFavourites(favouriteAdapter.entries().map { it.id })
        }
        favouriteIds = CoreHolder.core.favourites()
        CoreHolder.flushAsync()
        refresh()
    }

    private fun onRowLongClick(row: SearchRow) {
        if (row is SearchRow.App) showFavouriteDialog(row.entry)
    }

    /** Pin or unpin [entry]; the dialog is the only way to change the set. */
    private fun showFavouriteDialog(entry: Entry) {
        val pinned = entry.id in favouriteIds
        favouriteDialog?.dismiss()
        val dialog = AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setPositiveButton(
                if (pinned) R.string.remove_favourite else R.string.add_favourite,
            ) { _, _ ->
                CoreHolder.core.setFavourite(entry.id, !pinned)
                favouriteIds = CoreHolder.core.favourites()
                CoreHolder.flushAsync()
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnDismissListener {
            if (favouriteDialog === dialog) favouriteDialog = null
        }
        favouriteDialog = dialog
        dialog.show()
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
            is SearchRow.OpenUrl -> {
                if (!WebSearch.openUrl(this, row.url)) {
                    Toast.makeText(this, R.string.link_unavailable, Toast.LENGTH_SHORT).show()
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
        favouriteDialog?.dismiss()
        favouriteDialog = null
        repository.stopObserving(appsCallback)
        syncContactObserver(false)
        reloadHandler.removeCallbacks(reload)
        clockHandler.removeCallbacks(clockTick)
        icons.close()
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val LIMIT = 50u
        const val RELOAD_DEBOUNCE_MS = 300L
        const val REQUEST_HOME_ROLE = 1
        const val FAVOURITE_DRAG_LABEL = "favourite"
        const val FAVOURITE_DRAG_MIME = "application/vnd.oxide.favourite"
        const val DRAG_SLOP_DP = 24
        const val CLOCK_TICK_MS = 1_000L
    }
}
