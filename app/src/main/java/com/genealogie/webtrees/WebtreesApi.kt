package com.genealogie.webtrees

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class WebtreesApi(
    private val siteUrl: String,
    private val clientId: String,
    private val clientSecret: String
) {
    private var cachedToken: String? = null
    private var tokenExpiry: Long = 0

    private fun apiUrl(path: String) = "$siteUrl/index.php?route=$path"

    private suspend fun getToken(): String = withContext(Dispatchers.IO) {
        if (cachedToken != null && System.currentTimeMillis() < tokenExpiry) {
            return@withContext cachedToken!!
        }
        val conn = (URL(apiUrl("/oauth/token")).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
            val creds = Base64.encodeToString("$clientId:$clientSecret".toByteArray(), Base64.NO_WRAP)
            setRequestProperty("Authorization", "Basic $creds")
            outputStream.write("grant_type=client_credentials&scope=api_read_member".toByteArray())
        }
        val body = conn.inputStream.bufferedReader().readText()
        val json = JSONObject(body)
        val expiresIn = json.optLong("expires_in", 3600)
        cachedToken = json.getString("access_token")
        tokenExpiry = System.currentTimeMillis() + (expiresIn - 60) * 1000
        cachedToken!!
    }

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val token = getToken()
        val query = if (params.isEmpty()) "" else "&" + params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = (URL(apiUrl(path) + query).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
        }
        return JSONObject(conn.inputStream.bufferedReader().readText())
    }

    suspend fun downloadBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val token = getToken()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 20000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("User-Agent", "WebtreesApp/1.0")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                BitmapFactory.decodeStream(conn.inputStream)
            } else null
        } catch (e: Exception) { null }
    }

    suspend fun getTrees(): List<Tree> = withContext(Dispatchers.IO) {
        val json = get("/api/get-trees")
        val arr = json.getJSONArray("trees")
        (0 until arr.length()).map { i ->
            val t = arr.getJSONObject(i)
            Tree(t.getInt("id"), t.getString("name"), t.getString("title"))
        }
    }

    suspend fun listMediaFiles(
        tree: String,
        folder: String = "",
        recursive: Boolean = true
    ): List<MediaFile> = withContext(Dispatchers.IO) {
        val params = mutableMapOf("tree" to tree, "recursive" to recursive.toString())
        if (folder.isNotEmpty()) params["folder"] = folder
        val json = get("/api/list-media-files", params)
        val arr = json.optJSONArray("files") ?: return@withContext emptyList()
        (0 until arr.length()).map { i ->
            val f = arr.getJSONObject(i)
            MediaFile(
                filename = f.optString("filename"),
                path     = f.optString("path"),
                sha256   = f.optString("sha256").ifEmpty { null }
            )
        }
    }

    suspend fun searchPersons(tree: String, query: String): List<Person> = withContext(Dispatchers.IO) {
        val json = get("/api/search-general", mapOf("tree" to tree, "query" to query))
        val arr = json.optJSONArray("records") ?: return@withContext emptyList()
        val xrefs = (0 until arr.length()).map { arr.getJSONObject(it).getString("xref") }
        xrefs.map { getPersonDetail(tree, it) }
    }

    suspend fun getPersonDetail(tree: String, xref: String): Person = withContext(Dispatchers.IO) {
        val json = get("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "json"))
        parsePerson(tree, xref, json)
    }

    private fun parsePerson(tree: String, xref: String, json: JSONObject): Person {
        val persons = json.optJSONArray("persons") ?: return Person(xref, tree)
        if (persons.length() == 0) return Person(xref, tree)

        // Build a name map for all persons in the response (id -> full name)
        val nameMap = mutableMapOf<String, String>()
        for (i in 0 until persons.length()) {
            val person = persons.getJSONObject(i)
            val id = person.optString("id")
            val fullText = person.optJSONArray("names")
                ?.optJSONObject(0)
                ?.optJSONArray("nameForms")
                ?.optJSONObject(0)
                ?.optString("fullText") ?: ""
            if (id.isNotEmpty()) nameMap[id] = fullText
        }

        // Find the target person by xref
        var targetPerson: org.json.JSONObject? = null
        for (i in 0 until persons.length()) {
            val person = persons.getJSONObject(i)
            if (person.optString("id") == xref) {
                targetPerson = person
                break
            }
        }
        val p = targetPerson ?: persons.getJSONObject(0)

        var givenName = ""
        var surname = ""
        val parts = p.optJSONArray("names")
            ?.optJSONObject(0)
            ?.optJSONArray("nameForms")
            ?.optJSONObject(0)
            ?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val type = part.optString("type")
                val value = part.optString("value")
                when {
                    type.contains("Given")   -> givenName = value
                    type.contains("Surname") -> surname = value
                }
            }
        }

        val gender = when (p.optJSONObject("gender")?.optString("type")) {
            "http://gedcomx.org/Male"   -> "Homme"
            "http://gedcomx.org/Female" -> "Femme"
            else -> ""
        }

        var birthDate = ""; var birthPlace = ""
        var deathDate = ""; var deathPlace = ""
        val facts = p.optJSONArray("facts")
        if (facts != null) {
            for (i in 0 until facts.length()) {
                val fact = facts.getJSONObject(i)
                val type  = fact.optString("type")
                val date  = fact.optJSONObject("date")?.optString("original") ?: ""
                val place = fact.optJSONObject("place")?.optString("original") ?: ""
                when {
                    type.contains("Birth") -> { birthDate = date; birthPlace = place }
                    type.contains("Death") -> { deathDate = date; deathPlace = place }
                }
            }
        }

        // Parse relationships: marriages, parents, children
        val marriages = mutableListOf<Marriage>()
        val parents   = mutableListOf<PersonRef>()
        val children  = mutableListOf<PersonRef>()

        val relationships = json.optJSONArray("relationships")
        if (relationships != null) {
            for (i in 0 until relationships.length()) {
                val rel = relationships.getJSONObject(i)
                val type = rel.optString("type")
                val p1 = rel.optJSONObject("person1")?.optString("resource")?.removePrefix("#persons/") ?: ""
                val p2 = rel.optJSONObject("person2")?.optString("resource")?.removePrefix("#persons/") ?: ""

                when {
                    type.contains("Couple") && (p1 == xref || p2 == xref) -> {
                        val spouseXref = if (p1 == xref) p2 else p1
                        val spouseName = nameMap[spouseXref] ?: spouseXref
                        var marDate = ""; var marPlace = ""
                        val relFacts = rel.optJSONArray("facts")
                        if (relFacts != null) {
                            for (j in 0 until relFacts.length()) {
                                val f = relFacts.getJSONObject(j)
                                if (f.optString("type").contains("Marriage")) {
                                    marDate  = f.optJSONObject("date")?.optString("original") ?: ""
                                    marPlace = f.optJSONObject("place")?.optString("original") ?: ""
                                }
                            }
                        }
                        marriages.add(Marriage(marDate, marPlace, spouseXref, spouseName))
                    }
                    type.contains("ParentChild") && p2 == xref -> {
                        val parentName = nameMap[p1] ?: p1
                        if (p1.isNotEmpty()) parents.add(PersonRef(p1, parentName))
                    }
                    type.contains("ParentChild") && p1 == xref -> {
                        val childName = nameMap[p2] ?: p2
                        if (p2.isNotEmpty()) children.add(PersonRef(p2, childName))
                    }
                }
            }
        }

        // Extract first image URL from sourceDescriptions[]
        var photoUrl: String? = null
        val sources = json.optJSONArray("sourceDescriptions")
        if (sources != null) {
            for (i in 0 until sources.length()) {
                val src = sources.getJSONObject(i)
                val mediaType = src.optString("mediaType")
                val about = src.optString("about")
                if (mediaType.startsWith("image/") && about.isNotEmpty()) {
                    // Resolve relative URLs
                    photoUrl = if (about.startsWith("http")) about
                               else "$siteUrl/$about".replace("//", "/").replace(":/", "://")
                    break
                }
            }
        }

        return Person(xref, tree, givenName, surname, birthDate, birthPlace, deathDate, deathPlace, gender,
            marriages, parents, children, photoUrl)
    }
}


class WebtreesApi(
    private val siteUrl: String,
    private val clientId: String,
    private val clientSecret: String
) {
    private var cachedToken: String? = null
    private var tokenExpiry: Long = 0

    private fun apiUrl(path: String) = "$siteUrl/index.php?route=$path"

    private suspend fun getToken(): String = withContext(Dispatchers.IO) {
        if (cachedToken != null && System.currentTimeMillis() < tokenExpiry) {
            return@withContext cachedToken!!
        }
        val conn = (URL(apiUrl("/oauth/token")).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
            val creds = Base64.encodeToString("$clientId:$clientSecret".toByteArray(), Base64.NO_WRAP)
            setRequestProperty("Authorization", "Basic $creds")
            outputStream.write("grant_type=client_credentials&scope=api_read_member".toByteArray())
        }
        val body = conn.inputStream.bufferedReader().readText()
        val json = JSONObject(body)
        val expiresIn = json.optLong("expires_in", 3600)
        cachedToken = json.getString("access_token")
        tokenExpiry = System.currentTimeMillis() + (expiresIn - 60) * 1000
        cachedToken!!
    }

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val token = getToken()
        val query = if (params.isEmpty()) "" else "&" + params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = (URL(apiUrl(path) + query).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
        }
        return JSONObject(conn.inputStream.bufferedReader().readText())
    }

    suspend fun getTrees(): List<Tree> = withContext(Dispatchers.IO) {
        val json = get("/api/get-trees")
        val arr = json.getJSONArray("trees")
        (0 until arr.length()).map { i ->
            val t = arr.getJSONObject(i)
            Tree(t.getInt("id"), t.getString("name"), t.getString("title"))
        }
    }

    suspend fun searchPersons(tree: String, query: String): List<Person> = withContext(Dispatchers.IO) {
        val json = get("/api/search-general", mapOf("tree" to tree, "query" to query))
        val arr = json.optJSONArray("records") ?: return@withContext emptyList()
        val xrefs = (0 until arr.length()).map { arr.getJSONObject(it).getString("xref") }
        xrefs.map { getPersonDetail(tree, it) }
    }

    suspend fun getPersonDetail(tree: String, xref: String): Person = withContext(Dispatchers.IO) {
        val json = get("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "json"))
        parsePerson(tree, xref, json)
    }

    private fun parsePerson(tree: String, xref: String, json: JSONObject): Person {
        val persons = json.optJSONArray("persons") ?: return Person(xref, tree)
        if (persons.length() == 0) return Person(xref, tree)

        // Build a name map for all persons in the response (id -> full name)
        val nameMap = mutableMapOf<String, String>()
        for (i in 0 until persons.length()) {
            val person = persons.getJSONObject(i)
            val id = person.optString("id")
            val fullText = person.optJSONArray("names")
                ?.optJSONObject(0)
                ?.optJSONArray("nameForms")
                ?.optJSONObject(0)
                ?.optString("fullText") ?: ""
            if (id.isNotEmpty()) nameMap[id] = fullText
        }

        // Find the target person by xref
        var targetPerson: org.json.JSONObject? = null
        for (i in 0 until persons.length()) {
            val person = persons.getJSONObject(i)
            if (person.optString("id") == xref) {
                targetPerson = person
                break
            }
        }
        val p = targetPerson ?: persons.getJSONObject(0)

        var givenName = ""
        var surname = ""
        val parts = p.optJSONArray("names")
            ?.optJSONObject(0)
            ?.optJSONArray("nameForms")
            ?.optJSONObject(0)
            ?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                val type = part.optString("type")
                val value = part.optString("value")
                when {
                    type.contains("Given")   -> givenName = value
                    type.contains("Surname") -> surname = value
                }
            }
        }

        val gender = when (p.optJSONObject("gender")?.optString("type")) {
            "http://gedcomx.org/Male"   -> "Homme"
            "http://gedcomx.org/Female" -> "Femme"
            else -> ""
        }

        var birthDate = ""; var birthPlace = ""
        var deathDate = ""; var deathPlace = ""
        val facts = p.optJSONArray("facts")
        if (facts != null) {
            for (i in 0 until facts.length()) {
                val fact = facts.getJSONObject(i)
                val type  = fact.optString("type")
                val date  = fact.optJSONObject("date")?.optString("original") ?: ""
                val place = fact.optJSONObject("place")?.optString("original") ?: ""
                when {
                    type.contains("Birth") -> { birthDate = date; birthPlace = place }
                    type.contains("Death") -> { deathDate = date; deathPlace = place }
                }
            }
        }

        // Parse relationships: marriages, parents, children
        val marriages = mutableListOf<Marriage>()
        val parents   = mutableListOf<PersonRef>()
        val children  = mutableListOf<PersonRef>()

        val relationships = json.optJSONArray("relationships")
        if (relationships != null) {
            for (i in 0 until relationships.length()) {
                val rel = relationships.getJSONObject(i)
                val type = rel.optString("type")
                val p1 = rel.optJSONObject("person1")?.optString("resource")?.removePrefix("#persons/") ?: ""
                val p2 = rel.optJSONObject("person2")?.optString("resource")?.removePrefix("#persons/") ?: ""

                when {
                    type.contains("Couple") && (p1 == xref || p2 == xref) -> {
                        val spouseXref = if (p1 == xref) p2 else p1
                        val spouseName = nameMap[spouseXref] ?: spouseXref
                        var marDate = ""; var marPlace = ""
                        val relFacts = rel.optJSONArray("facts")
                        if (relFacts != null) {
                            for (j in 0 until relFacts.length()) {
                                val f = relFacts.getJSONObject(j)
                                if (f.optString("type").contains("Marriage")) {
                                    marDate  = f.optJSONObject("date")?.optString("original") ?: ""
                                    marPlace = f.optJSONObject("place")?.optString("original") ?: ""
                                }
                            }
                        }
                        marriages.add(Marriage(marDate, marPlace, spouseXref, spouseName))
                    }
                    type.contains("ParentChild") && p2 == xref -> {
                        // xref is the child → p1 is a parent
                        val parentName = nameMap[p1] ?: p1
                        if (p1.isNotEmpty()) parents.add(PersonRef(p1, parentName))
                    }
                    type.contains("ParentChild") && p1 == xref -> {
                        // xref is the parent → p2 is a child
                        val childName = nameMap[p2] ?: p2
                        if (p2.isNotEmpty()) children.add(PersonRef(p2, childName))
                    }
                }
            }
        }

        return Person(xref, tree, givenName, surname, birthDate, birthPlace, deathDate, deathPlace, gender,
            marriages, parents, children)
    }
}
