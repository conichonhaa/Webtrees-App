package com.genealogie.webtrees

import android.app.Activity
import android.content.Intent
import com.google.android.material.bottomnavigation.BottomNavigationView

// HomeActivity is always at the bottom of the back stack. The bottom bar returns to a
// screen that is already open instead of stacking a second copy
object AppNavigation {
    const val EXTRA_TAB = "nav_tab"

    // What MainActivity, the web view, has to show
    const val EXTRA_SECTION = "nav_section"
    const val SECTION_SITE = "site"
    const val SECTION_PROFILE = "profile"
    const val SECTION_SETTINGS = "settings"
    const val SECTION_API = "api"

    // Person pages keep the tab they were opened from
    private fun currentTab(activity: Activity) = activity.intent.getIntExtra(EXTRA_TAB, R.id.nav_search)

    fun attach(activity: Activity, bar: BottomNavigationView, tab: Int = currentTab(activity)) {
        bar.menu.findItem(tab)?.isChecked = true
        bar.setOnItemSelectedListener { item ->
            open(activity, item.itemId)
            false // another screen opens, this one keeps its own tab
        }
        bar.setOnItemReselectedListener { item -> open(activity, item.itemId) }
    }

    fun open(activity: Activity, itemId: Int) {
        when (itemId) {
            R.id.nav_home    -> openScreen(activity, HomeActivity::class.java)
            R.id.nav_profile -> openWeb(activity, SECTION_PROFILE)
            R.id.nav_search  -> openApiScreen(activity, IndividualsActivity::class.java)
            R.id.nav_stats   -> openApiScreen(activity, StatisticsActivity::class.java)
        }
    }

    fun openWeb(activity: Activity, section: String) {
        activity.startActivity(screenIntent(activity, MainActivity::class.java).putExtra(EXTRA_SECTION, section))
    }

    fun openPerson(activity: Activity, tree: String, xref: String, tab: Int = currentTab(activity)) {
        activity.startActivity(Intent(activity, PersonDetailActivity::class.java)
            .putExtra("tree", tree)
            .putExtra("xref", xref)
            .putExtra(EXTRA_TAB, tab))
    }

    // "page" is a page name of TreeContents
    fun openTreePage(activity: Activity, tree: String, page: String, tab: Int = currentTab(activity)) {
        if (page.startsWith("${TreeContents.PERSON}:")) {
            openPerson(activity, tree, page.substringAfter(":"), tab)
            return
        }
        activity.startActivity(Intent(activity, TreeListActivity::class.java)
            .putExtra("tree", tree)
            .putExtra("page", page)
            .putExtra(EXTRA_TAB, tab))
    }

    private fun openApiScreen(activity: Activity, screen: Class<out Activity>) {
        if (PreferencesManager(activity).hasOAuthCredentials()) openScreen(activity, screen)
        else openWeb(activity, SECTION_API)
    }

    private fun openScreen(activity: Activity, screen: Class<out Activity>) {
        if (!screen.isInstance(activity)) activity.startActivity(screenIntent(activity, screen))
    }

    private fun screenIntent(activity: Activity, screen: Class<out Activity>) =
        Intent(activity, screen).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
