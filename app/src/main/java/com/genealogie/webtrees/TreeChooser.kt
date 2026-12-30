package com.genealogie.webtrees

import android.app.Activity
import androidx.appcompat.app.AlertDialog

// "onChosen" is called only when another tree than the current one is picked
fun Activity.showTreeChooser(title: String, trees: List<Tree>, current: String, onChosen: (Tree) -> Unit) {
    AlertDialog.Builder(this)
        .setTitle(title)
        .setSingleChoiceItems(trees.map { it.title }.toTypedArray(), trees.indexOfFirst { it.name == current }) { dialog, which ->
            dialog.dismiss()
            if (trees[which].name != current) onChosen(trees[which])
        }
        .setNegativeButton("Annuler", null)
        .show()
}
