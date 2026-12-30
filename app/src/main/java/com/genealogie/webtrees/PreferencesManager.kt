package com.genealogie.webtrees

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class RecentPerson(val tree: String, val xref: String, val name: String, val gender: String, val lifespan: String)

class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("WebtreesPrefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_SITE_URL = "site_url"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_DEFAULT_TREE = "default_tree"
        private const val KEY_SETUP_COMPLETED = "setup_completed"
        private const val KEY_OAUTH_CLIENT_ID = "oauth_client_id"
        private const val KEY_OAUTH_CLIENT_SECRET = "oauth_client_secret"
        private const val KEY_CACHED_TREES = "cached_trees"
        private const val KEY_RECENT_PERSONS = "recent_persons"
        private const val MAX_RECENT_PERSONS = 30

        // Tree name saved by the setup, before the real trees are known
        const val PLACEHOLDER_TREE = "default"
    }
    
    // Sauvegarder l'URL du site
    fun saveSiteUrl(url: String) {
        prefs.edit().putString(KEY_SITE_URL, url).apply()
    }
    
    fun getSiteUrl(): String? {
        return prefs.getString(KEY_SITE_URL, null)
    }
    
    // Sauvegarder les identifiants
    fun saveCredentials(username: String, password: String) {
        prefs.edit()
            .putString(KEY_USERNAME, username)
            .putSecret(KEY_PASSWORD, password)
            .apply()
    }
    
    fun getUsername(): String? {
        return prefs.getString(KEY_USERNAME, null)
    }
    
    fun getPassword(): String? {
        return getSecret(KEY_PASSWORD)
    }
    
    // Sauvegarder l'arbre par défaut
    fun saveDefaultTree(treeName: String) {
        prefs.edit().putString(KEY_DEFAULT_TREE, treeName).apply()
    }
    
    fun getDefaultTree(): String? {
        return prefs.getString(KEY_DEFAULT_TREE, null)
    }
    
    // Marquer la configuration comme terminée
    fun setSetupCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_SETUP_COMPLETED, completed).apply()
    }
    
    fun isSetupCompleted(): Boolean {
        return prefs.getBoolean(KEY_SETUP_COMPLETED, false) &&
            canRead(KEY_PASSWORD) && canRead(KEY_OAUTH_CLIENT_SECRET)
    }

    // Les secrets sont chiffrés sous une autre clé ; les anciennes versions les gardaient en clair
    private fun encryptedKey(key: String) = "${key}_encrypted"

    private fun SharedPreferences.Editor.putSecret(key: String, value: String): SharedPreferences.Editor {
        val encrypted = SecretCipher.encrypt(value)
            ?: return putString(key, value).remove(encryptedKey(key))
        return putString(encryptedKey(key), encrypted).remove(key)
    }

    private fun getSecret(key: String): String? {
        prefs.getString(encryptedKey(key), null)?.let { return SecretCipher.decrypt(it) }
        val plain = prefs.getString(key, null) ?: return null
        prefs.edit().putSecret(key, plain).apply()
        return plain
    }

    // Faux si le secret existe mais ne peut plus être déchiffré : il faut alors le ressaisir
    private fun canRead(key: String) = !prefs.contains(encryptedKey(key)) || getSecret(key) != null
    
    fun saveOAuthCredentials(clientId: String, clientSecret: String) {
        prefs.edit()
            .putString(KEY_OAUTH_CLIENT_ID, clientId)
            .putSecret(KEY_OAUTH_CLIENT_SECRET, clientSecret)
            .apply()
    }

    fun getOAuthClientId(): String? = prefs.getString(KEY_OAUTH_CLIENT_ID, null)
    fun getOAuthClientSecret(): String? = getSecret(KEY_OAUTH_CLIENT_SECRET)
    fun hasOAuthCredentials() = !getOAuthClientId().isNullOrEmpty() && !getOAuthClientSecret().isNullOrEmpty()

    fun saveCachedTrees(trees: List<Tree>) {
        val arr = JSONArray()
        trees.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("name", t.name)
                put("title", t.title)
            })
        }
        prefs.edit().putString(KEY_CACHED_TREES, arr.toString()).apply()
    }

    fun getCachedTrees(): List<Tree> {
        val str = prefs.getString(KEY_CACHED_TREES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(str)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                Tree(obj.getInt("id"), obj.getString("name"), obj.getString("title"))
            }
        } catch (e: Exception) { emptyList() }
    }

    // Fiches consultées, la plus récente en premier
    fun addRecentPerson(person: RecentPerson) {
        val others = readRecentPersons().filterNot { it.tree == person.tree && it.xref == person.xref }
        val arr = JSONArray()
        (listOf(person) + others).take(MAX_RECENT_PERSONS).forEach { p ->
            arr.put(JSONObject().apply {
                put("tree", p.tree)
                put("xref", p.xref)
                put("name", p.name)
                put("gender", p.gender)
                put("lifespan", p.lifespan)
            })
        }
        prefs.edit().putString(KEY_RECENT_PERSONS, arr.toString()).apply()
    }

    fun getRecentPersons(tree: String): List<RecentPerson> = readRecentPersons().filter { it.tree == tree }

    private fun readRecentPersons(): List<RecentPerson> {
        val str = prefs.getString(KEY_RECENT_PERSONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(str)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                RecentPerson(obj.getString("tree"), obj.getString("xref"), obj.getString("name"),
                    obj.optString("gender"), obj.optString("lifespan"))
            }
        } catch (e: Exception) { emptyList() }
    }

    // Effacer toutes les données (pour se déconnecter)
    fun clearAll() {
        prefs.edit().clear().apply()
        SecretCipher.forget()
    }
}
