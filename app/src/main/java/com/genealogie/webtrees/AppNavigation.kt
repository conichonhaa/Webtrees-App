package com.genealogie.webtrees

import android.app.Activity
import android.content.Intent
import com.google.android.material.bottomnavigation.BottomNavigationView

// Bottom bar for the screens opened on top of MainActivity: web sections go back to
// MainActivity, search and statistics return to their screen if it is in the back stack
object AppNavigation {
    const val EXTRA_SECTION = "nav_section"
    const val SECTION_HOME = "home"
    const val SECTION_PROFILE = "profile"
    const val EXTRA_TAB = "nav_tab"

    // Person pages keep the tab they were opened from
    fun currentTab(activity: Activity) = activity.intent.getIntExtra(EXTRA_TAB, R.id.nav_search)

    fun attach(activity: Activity, bar: BottomNavigationView, tab: Int = currentTab(activity)) {
        bar.menu.findItem(tab)?.isChecked = true
        bar.setOnItemSelectedListener { item ->
            open(activity, item.itemId)
            false // another screen opens, this one keeps its own tab
        }
        bar.setOnItemReselectedListener { item -> open(activity, item.itemId) }
    }

    private fun open(activity: Activity, itemId: Int) {
        when (itemId) {
            R.id.nav_home    -> openMain(activity, SECTION_HOME)
            R.id.nav_profile -> openMain(activity, SECTION_PROFILE)
            R.id.nav_search  -> openScreen(activity, IndividualsActivity::class.java)
            R.id.nav_stats   -> openScreen(activity, StatisticsActivity::class.java)
        }
    }

    private fun openMain(activity: Activity, section: String) {
        activity.startActivity(Intent(activity, MainActivity::class.java)
            .putExtra(EXTRA_SECTION, section)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun openScreen(activity: Activity, screen: Class<out Activity>) {
        if (screen.isInstance(activity)) return
        activity.startActivity(Intent(activity, screen)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
