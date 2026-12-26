package com.genealogie.webtrees

import android.app.Activity
import android.content.Intent
import com.google.android.material.bottomnavigation.BottomNavigationView

// Bottom bar for the screens opened on top of MainActivity: web sections go back to
// MainActivity, search returns to the search screen already in the back stack
object AppNavigation {
    const val EXTRA_SECTION = "nav_section"
    const val SECTION_HOME = "home"
    const val SECTION_PROFILE = "profile"

    fun attach(activity: Activity, bar: BottomNavigationView) {
        bar.menu.findItem(R.id.nav_search).isChecked = true
        bar.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home    -> { openMain(activity, SECTION_HOME); false }
                R.id.nav_profile -> { openMain(activity, SECTION_PROFILE); false }
                R.id.nav_search, R.id.nav_stats -> { openSearch(activity); true }
                else -> false
            }
        }
        bar.setOnItemReselectedListener { item ->
            if (item.itemId == R.id.nav_search || item.itemId == R.id.nav_stats) openSearch(activity)
        }
    }

    private fun openMain(activity: Activity, section: String) {
        activity.startActivity(Intent(activity, MainActivity::class.java)
            .putExtra(EXTRA_SECTION, section)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun openSearch(activity: Activity) {
        if (activity is IndividualsActivity) return
        activity.startActivity(Intent(activity, IndividualsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
