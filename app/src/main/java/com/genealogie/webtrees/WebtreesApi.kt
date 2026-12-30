package com.genealogie.webtrees

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class MediaImage(val thumbnail: Bitmap, val fullUrl: String?)

class WebtreesApi(
    private val siteUrl: String,
    private val clientId: String,
    private val clientSecret: String,
    private val username: String = "",
    private val password: String = ""
) {
    // Shared across instances so each opened person page reuses the same token and web session
    companion object {
        private val tokenCache = ConcurrentHashMap<String, Pair<String, Long>>()
        private val sessionCache = ConcurrentHashMap<String, Pair<Map<String, String>, Long>>()
        private val sessionMutex = Mutex()
        private val treeCache = ConcurrentHashMap<String, Pair<TreeData, Long>>()
        private val treeMutex = Mutex()

        // Null while the site or the API credentials are missing
        fun from(prefs: PreferencesManager): WebtreesApi? {
            val siteUrl = prefs.getSiteUrl()
            if (siteUrl.isNullOrEmpty() || !prefs.hasOAuthCredentials()) return null
            return WebtreesApi(siteUrl, prefs.getOAuthClientId()!!, prefs.getOAuthClientSecret()!!,
                username = prefs.getUsername() ?: "",
                password = prefs.getPassword() ?: "")
        }
    }

    private val tokenKey = "$siteUrl|$clientId|$clientSecret"
    private val sessionKey = "$siteUrl|$username|$password"

    private fun apiUrl(path: String) = "$siteUrl/index.php?route=$path"

    private suspend fun getToken(): String = withContext(Dispatchers.IO) {
        tokenCache[tokenKey]?.let { (token, expiry) ->
            if (System.currentTimeMillis() < expiry) return@withContext token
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
        val token = json.getString("access_token")
        tokenCache[tokenKey] = token to System.currentTimeMillis() + (expiresIn - 60) * 1000
        token
    }

    private suspend fun get(
        path: String,
        params: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 15000
    ): JSONObject {
        val token = getToken()
        val query = if (params.isEmpty()) "" else "&" + params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = (URL(apiUrl(path) + query).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
        }
        return JSONObject(conn.inputStream.bufferedReader().readText())
    }

    private suspend fun getRawText(path: String, params: Map<String, String> = emptyMap()): String {
        val token = getToken()
        val query = if (params.isEmpty()) "" else "&" + params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = (URL(apiUrl(path) + query).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
        }
        return try { conn.inputStream.bufferedReader().readText() }
        catch (e: Exception) { "ERROR ${conn.responseCode}: ${e.message}" }
    }

    private fun openWeb(url: String, cookies: Map<String, String>): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 20000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "WebtreesApp/1.0")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
            if (cookies.isNotEmpty()) {
                setRequestProperty("Cookie", cookies.values.joinToString("; ") { it.substringBefore(";") })
            }
        }

    // Follows redirects manually so the session cookie is sent on every hop
    private fun openWebFollowing(start: String, cookies: Map<String, String>): HttpURLConnection {
        var url = start
        repeat(5) {
            val conn = openWeb(url, cookies)
            val loc = conn.getHeaderField("Location")
            if (conn.responseCode !in 300..399 || loc == null) return conn
            conn.disconnect()
            url = URL(URL(url), loc).toString()
        }
        return openWeb(url, cookies)
    }

    // Keeps the whole Set-Cookie header by cookie name, so that the web view can reuse it.
    // Later headers win: a regenerated session id replaces the old one
    private fun storeCookies(jar: MutableMap<String, String>, conn: HttpURLConnection) {
        conn.headerFields["Set-Cookie"]?.forEach { header ->
            val name = header.substringBefore(";").substringBefore("=").trim()
            if (name.isNotEmpty()) jar[name] = header
        }
    }

    // Set-Cookie headers of a signed-in web session, null if the sign-in fails
    suspend fun getWebSession(): List<String>? = getSessionCookies()?.values?.toList()

    private suspend fun getSessionCookies(): Map<String, String>? = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            sessionCache[sessionKey]?.let { (jar, expiry) ->
                if (System.currentTimeMillis() < expiry) return@withContext jar
            }
            login()
        }
    }

    private fun login(): Map<String, String>? {
        val base = siteUrl.trimEnd('/')
        val user = username.ifEmpty { clientId }
        val pass = password.ifEmpty { clientSecret }
        val jar = linkedMapOf<String, String>()
        return try {
            // Second attempt reuses the session cookie webtrees issued on the first one,
            // so the login page (and its CSRF token) belongs to that session
            repeat(2) {
                val getConn = openWeb("$base/index.php?route=/login&_=${System.currentTimeMillis()}", jar)
                val html = try { getConn.inputStream.bufferedReader().readText() } catch (e: Exception) { "" }
                storeCookies(jar, getConn)
                val csrfInput = Regex("""<input[^>]*name=["'](_csrf|_token)["'][^>]*>""").find(html)
                val csrfName = csrfInput?.groupValues?.get(1) ?: "_csrf"
                val csrf = csrfInput?.value?.let { Regex("""value=["']([^"']*)["']""").find(it)?.groupValues?.get(1) } ?: ""

                val postConn = openWeb("$base/index.php?route=/login", jar).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    val body = "username=${URLEncoder.encode(user, "UTF-8")}" +
                        "&password=${URLEncoder.encode(pass, "UTF-8")}" +
                        "&url=&$csrfName=${URLEncoder.encode(csrf, "UTF-8")}"
                    outputStream.write(body.toByteArray())
                }
                val postCode = postConn.responseCode
                val postLoc = postConn.getHeaderField("Location") ?: ""
                storeCookies(jar, postConn)
                if (postCode in 300..399 && !postLoc.contains("login", ignoreCase = true)) {
                    sessionCache[sessionKey] = jar to System.currentTimeMillis() + 55 * 60 * 1000
                    return jar
                }
            }
            null
        } catch (e: Exception) {
            Log.e("WebtreesApi", "login: ${e.message}")
            null
        }
    }

    private fun mediaPageUrl(tree: String, objeXref: String): String =
        "${siteUrl.trimEnd('/')}/index.php?route=${URLEncoder.encode("/tree/$tree/media/$objeXref", "UTF-8")}"

    private fun checkOk(conn: HttpURLConnection) {
        if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${conn.responseCode}")
    }

    // Returns the final URL and HTML, null if the account cannot see the page; drops an expired
    // web session and logs in again once
    private suspend fun fetchMediaPage(url: String): Pair<URL, String>? {
        repeat(2) {
            val cookies = getSessionCookies() ?: throw IOException("connexion au site refusée")
            val conn = openWebFollowing(url, cookies)
            if (conn.responseCode in 400..499) return null
            checkOk(conn)
            if (Regex("route=(%2F|/)login", RegexOption.IGNORE_CASE).containsMatchIn(conn.url.toString())) {
                sessionCache.remove(sessionKey)
                return@repeat
            }
            return conn.url to conn.inputStream.bufferedReader().readText()
        }
        throw IOException("session refusée")
    }

    // A media without image (PDF, not visible) gives null, a failed download gives a failure
    suspend fun downloadMediaImage(tree: String, objeXref: String): Result<MediaImage?> = withContext(Dispatchers.IO) {
        var failure = Exception("media $objeXref")
        repeat(2) {
            try {
                return@withContext Result.success(readMediaImage(tree, objeXref))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("WebtreesApi", "downloadMediaImage($objeXref): ${e.message}")
                failure = e
            }
        }
        Result.failure(failure)
    }

    // Thumbnail URLs are signed by webtrees, so they are read from the media page HTML
    private suspend fun readMediaImage(tree: String, objeXref: String): MediaImage? {
        val (pageUrl, html) = fetchMediaPage(mediaPageUrl(tree, objeXref)) ?: return null
        val imgTag = Regex("""<img\b[^>]*media-thumbnail[^>]*>""", RegexOption.IGNORE_CASE)
            .find(html)?.value ?: return null
        val srcset = Regex("""srcset=["']([^"']+)["']""").find(imgTag)?.groupValues?.get(1)
        val thumbSrc = srcset?.split(",")?.firstOrNull()?.trim()?.substringBefore(" ")
            ?: Regex("""\bsrc=["']([^"']+)["']""").find(imgTag)?.groupValues?.get(1)
            ?: return null
        val cookies = getSessionCookies() ?: throw IOException("connexion au site refusée")
        val thumbConn = openWebFollowing(URL(pageUrl, thumbSrc.replace("&amp;", "&")).toString(), cookies)
        checkOk(thumbConn)
        val thumbnail = decodeSampled(thumbConn.inputStream.readBytes(), 800) ?: throw IOException("image illisible")
        val fullHref = Regex("""href=["']([^"']*media-download[^"']*)["']""").find(html)?.groupValues?.get(1)
        return MediaImage(thumbnail, fullHref?.let { URL(pageUrl, it.replace("&amp;", "&")).toString() })
    }

    suspend fun downloadFullImage(url: String, maxSize: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val cookies = getSessionCookies() ?: return@withContext null
            val conn = openWebFollowing(url, cookies)
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            decodeSampled(conn.inputStream.readBytes(), maxSize)
        } catch (e: Exception) {
            Log.e("WebtreesApi", "downloadFullImage: ${e.message}")
            null
        }
    }

    private fun decodeSampled(bytes: ByteArray, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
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
        val xrefs = (0 until arr.length())
            .map { arr.getJSONObject(it).getString("xref") }
            .distinct()
        xrefs
            .map { getPersonDetail(tree, it, fetchMedia = false) }
            .filter { it.fullName.isNotEmpty() }
            .groupBy { "${it.fullName.replace(Regex("\\s+"), " ").trim()}|${it.birthDate}" }
            .map { (_, group) ->
                group.maxByOrNull {
                    (if (it.gender.isNotEmpty()) 1 else 0) +
                    (if (it.birthPlace.isNotEmpty()) 1 else 0) +
                    (if (it.parents.isNotEmpty()) 1 else 0) +
                    (if (it.children.isNotEmpty()) 1 else 0) +
                    (if (it.marriages.isNotEmpty()) 1 else 0)
                }!!
            }
            .sortedBy { it.fullName.replace(Regex("\\s+"), " ").trim() }
    }

    // The API has no statistics or "list all" endpoint, so the whole tree is read once and
    // shared by the home and statistics screens
    suspend fun getTreeData(tree: String, refresh: Boolean = false): TreeData = withContext(Dispatchers.IO) {
        treeMutex.withLock {
            val key = "$tokenKey|$tree"
            if (!refresh) treeCache[key]?.let { (data, expiry) ->
                if (System.currentTimeMillis() < expiry) return@withContext data
            }
            getToken()
            val data = coroutineScope {
                val individuals = async { allRecords(tree, "INDI") }
                val families = async { allRecords(tree, "FAM") }
                val sources = async { runCatching { allRecords(tree, "SOUR") }.getOrNull() }
                val repositories = async { runCatching { allRecords(tree, "REPO") }.getOrNull() }
                val records = individuals.await() + families.await()
                TreeData(
                    TreeStatistics.compute(records, sources.await()?.size, repositories.await()?.size),
                    TreeStatistics.overview(records),
                    TreeContents(records, sources.await().orEmpty(), repositories.await().orEmpty())
                )
            }
            treeCache[key] = data to System.currentTimeMillis() + 30 * 60 * 1000
            data
        }
    }

    // General search matches the raw GEDCOM, and every record starts with "0 @X1@ TYPE":
    // searching for the type returns all the records of that type the account can see
    private suspend fun allRecords(tree: String, type: String): List<GedcomRecord> {
        val json = get("/api/search-general", mapOf(
            "tree" to tree,
            "query" to type,
            "search_individuals" to (type == "INDI").toString(),
            "search_families" to (type == "FAM").toString(),
            "search_sources" to (type == "SOUR").toString(),
            "search_repositories" to (type == "REPO").toString(),
            "include_record_data" to "true",
            "format" to "gedcom-record"
        ), readTimeoutMs = 60000)
        val arr = json.optJSONArray("records") ?: return emptyList()
        val gedcom = (0 until arr.length()).joinToString("\n") { arr.getJSONObject(it).optString("gedcom_data") }
        val records = TreeStatistics.parseRecords(gedcom).filter { it.type == type }
        check(arr.length() == 0 || records.isNotEmpty()) { "le serveur ne renvoie pas le contenu des fiches" }
        return records
    }

    suspend fun getPersonDetail(tree: String, xref: String, fetchMedia: Boolean = true): Person = withContext(Dispatchers.IO) {
        val json = get("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "json"))
        parsePerson(tree, xref, json, fetchMedia)
    }

    private fun genderLabel(person: JSONObject): String = when (person.optJSONObject("gender")?.optString("type")) {
        "http://gedcomx.org/Male"   -> "Homme"
        "http://gedcomx.org/Female" -> "Femme"
        else -> ""
    }

    private suspend fun parsePerson(tree: String, xref: String, json: JSONObject, fetchMedia: Boolean): Person {
        val persons = json.optJSONArray("persons") ?: return Person(xref, tree)
        if (persons.length() == 0) return Person(xref, tree)

        // Names and genders of every person in the response (target and relatives)
        val nameMap = mutableMapOf<String, String>()
        val genderMap = mutableMapOf<String, String>()
        for (i in 0 until persons.length()) {
            val person = persons.getJSONObject(i)
            val id = person.optString("id")
            val fullText = person.optJSONArray("names")
                ?.optJSONObject(0)
                ?.optJSONArray("nameForms")
                ?.optJSONObject(0)
                ?.optString("fullText") ?: ""
            if (id.isNotEmpty()) {
                nameMap[id] = fullText
                genderMap[id] = genderLabel(person)
            }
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

        val gender = genderLabel(p)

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
                        marriages.add(Marriage(marDate, marPlace, spouseXref, spouseName, genderMap[spouseXref] ?: ""))
                    }
                    type.contains("ParentChild") && p2 == xref -> {
                        val parentName = nameMap[p1] ?: p1
                        if (p1.isNotEmpty()) parents.add(PersonRef(p1, parentName, genderMap[p1] ?: ""))
                    }
                    type.contains("ParentChild") && p1 == xref -> {
                        val childName = nameMap[p2] ?: p2
                        if (p2.isNotEmpty()) children.add(PersonRef(p2, childName, genderMap[p2] ?: ""))
                    }
                }
            }
        }

        // GEDCOM-X sourceDescriptions are empty for media, so read OBJE links from the GEDCOM record
        val photos = if (fetchMedia) {
            PersonPhotos.of(getRawText("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "gedcom")), xref)
        } else PersonPhotos()

        return Person(xref, tree, givenName, surname, birthDate, birthPlace, deathDate, deathPlace, gender,
            marriages, parents, children, photos)
    }
}
