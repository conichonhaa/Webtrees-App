package com.genealogie.webtrees

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class WebtreesApi(
    private val siteUrl: String,
    private val clientId: String,
    private val clientSecret: String,
    private val username: String = "",
    private val password: String = ""
) {
    private var cachedToken: String? = null
    private var tokenExpiry: Long = 0
    private var cachedSessionCookies: Map<String, String>? = null
    private var sessionExpiry: Long = 0
    var sessionDebug = "not_tried"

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
                setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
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

    // Later Set-Cookie headers win, so a regenerated session id replaces the old one
    private fun storeCookies(jar: MutableMap<String, String>, conn: HttpURLConnection) {
        conn.headerFields["Set-Cookie"]?.forEach { header ->
            val pair = header.substringBefore(";")
            val name = pair.substringBefore("=").trim()
            if (name.isNotEmpty()) jar[name] = pair.substringAfter("=", "")
        }
    }

    private suspend fun getSessionCookies(): Map<String, String>? = withContext(Dispatchers.IO) {
        cachedSessionCookies?.let {
            if (System.currentTimeMillis() < sessionExpiry) {
                sessionDebug = "cached"
                return@withContext it
            }
        }
        val base = siteUrl.trimEnd('/')
        val user = username.ifEmpty { clientId }
        val pass = password.ifEmpty { clientSecret }
        val jar = linkedMapOf<String, String>()
        sessionDebug = "user=${if (username.isEmpty()) "EMPTY" else "set"}"
        try {
            // Second attempt reuses the session cookie webtrees issued on the first one,
            // so the login page (and its CSRF token) belongs to that session
            for (attempt in 1..2) {
                val getConn = openWeb("$base/index.php?route=/login&_=${System.currentTimeMillis()}", jar)
                val getCode = getConn.responseCode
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
                val loginOk = postCode in 300..399 && !postLoc.contains("login", ignoreCase = true)
                sessionDebug += "\n#$attempt GET=$getCode csrf=${if (csrf.isEmpty()) "EMPTY" else "ok"} " +
                    "POST=$postCode loc=${postLoc.takeLast(25)} jar=${jar.keys} loginOk=$loginOk"
                if (loginOk) {
                    cachedSessionCookies = jar
                    sessionExpiry = System.currentTimeMillis() + 55 * 60 * 1000
                    return@withContext jar
                }
            }
            null
        } catch (e: Exception) {
            sessionDebug += "\nexception:${e.message?.take(60)}"
            Log.e("WebtreesApi", "getSessionCookies: ${e.message}")
            null
        }
    }

    suspend fun downloadBitmap(url: String): Bitmap? = downloadBitmapWithStatus(url).first

    // url is the webtrees media page; the signed thumbnail URL is read from its HTML
    suspend fun downloadBitmapWithStatus(url: String): Pair<Bitmap?, String> = withContext(Dispatchers.IO) {
        try {
            val cookies = getSessionCookies() ?: return@withContext Pair(null, "no session")
            val pageConn = openWebFollowing(url, cookies)
            val pageCode = pageConn.responseCode
            val pageUrl = pageConn.url.toString()
            if (pageCode != HttpURLConnection.HTTP_OK) {
                val loc = pageConn.getHeaderField("Location")?.takeLast(50) ?: ""
                return@withContext Pair(null, "page http=$pageCode loc=$loc")
            }
            val html = pageConn.inputStream.bufferedReader().readText()
            val imgTag = Regex("""<img\b[^>]*media-thumbnail[^>]*>""", RegexOption.IGNORE_CASE).find(html)?.value
                ?: return@withContext Pair(null, "page ok, no thumbnail img (len=${html.length}) at ${pageUrl.takeLast(60)}")
            val srcset = Regex("""srcset=["']([^"']+)["']""").find(imgTag)?.groupValues?.get(1)
            val best = srcset?.split(",")?.lastOrNull()?.trim()?.substringBefore(" ")
                ?: Regex("""\bsrc=["']([^"']+)["']""").find(imgTag)?.groupValues?.get(1)
                ?: return@withContext Pair(null, "img without src")
            val imgUrl = URL(URL(pageUrl), best.replace("&amp;", "&")).toString()

            val imgConn = openWebFollowing(imgUrl, cookies)
            val code = imgConn.responseCode
            val ct = (imgConn.contentType ?: "?").take(30)
            if (code == HttpURLConnection.HTTP_OK) {
                val bm = BitmapFactory.decodeStream(imgConn.inputStream)
                Pair(bm, "img http=$code ct=$ct bm=${bm != null}")
            } else {
                Pair(null, "img http=$code ct=$ct url=${imgUrl.takeLast(80)}")
            }
        } catch (e: Exception) { Pair(null, "exc:${e.message?.take(60)}") }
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
            .map { getPersonDetail(tree, it, fetchPhoto = false) }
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

    suspend fun getPersonDetail(tree: String, xref: String, fetchPhoto: Boolean = true): Person = withContext(Dispatchers.IO) {
        val json = get("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "json"))
        parsePerson(tree, xref, json, fetchPhoto)
    }

    private suspend fun parsePerson(tree: String, xref: String, json: JSONObject, fetchPhoto: Boolean = true): Person {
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
        Log.d("WebtreesApi", "parsePerson($xref): sourceDescriptions count=${sources?.length() ?: 0}")
        if (sources != null && sources.length() > 0) {
            Log.d("WebtreesApi", "sourceDescriptions[0]=${sources.getJSONObject(0)}")
        }
        if (sources != null) {
            for (i in 0 until sources.length()) {
                val src = sources.getJSONObject(i)
                val mediaType = src.optString("mediaType")
                val about = src.optString("about")
                // Also try "uri" and "resourceId" fields used by some versions
                val uri = src.optString("uri").ifEmpty { src.optString("resourceId") }
                val candidate = about.ifEmpty { uri }
                Log.d("WebtreesApi", "  sd[$i] mediaType=$mediaType about=$about uri=$uri")
                if (candidate.isEmpty()) continue
                val isImage = mediaType.startsWith("image/") ||
                    candidate.contains(Regex("\\.(jpe?g|png|gif|webp|bmp)", RegexOption.IGNORE_CASE)) ||
                    candidate.contains("thumbnail") || candidate.contains("media-thumbnail") ||
                    candidate.contains("media")
                if (isImage) {
                    photoUrl = if (candidate.startsWith("http")) candidate
                               else "${siteUrl.trimEnd('/')}/${candidate.trimStart('/')}"
                    Log.d("WebtreesApi", "  → photoUrl=$photoUrl")
                    break
                }
            }
        }
        // Also check person.media[] for OBJE references to sourceDescriptions
        if (photoUrl == null) {
            val mediaRefs = p.optJSONArray("media")
            if (mediaRefs != null && sources != null) {
                for (i in 0 until mediaRefs.length()) {
                    val ref = mediaRefs.getJSONObject(i)
                    val sdId = ref.optJSONObject("description")?.optString("resource")
                        ?.removePrefix("#")
                    Log.d("WebtreesApi", "person.media[$i] sdId=$sdId")
                    if (sdId != null) {
                        for (j in 0 until sources.length()) {
                            val src = sources.getJSONObject(j)
                            if (src.optString("id") == sdId) {
                                val about = src.optString("about")
                                if (about.isNotEmpty()) {
                                    photoUrl = if (about.startsWith("http")) about
                                               else "${siteUrl.trimEnd('/')}/${about.trimStart('/')}"
                                    Log.d("WebtreesApi", "  → photoUrl via media ref=$photoUrl")
                                }
                                break
                            }
                        }
                    }
                    if (photoUrl != null) break
                }
            }
        }

        // If photoUrl not found in sourceDescriptions, try GEDCOM OBJE xrefs (one extra call, only on detail view)
        if (photoUrl == null && fetchPhoto) {
            val gedcom = getRawText("/api/get-record", mapOf("tree" to tree, "xref" to xref, "format" to "gedcom"))
            val firstObje = gedcom.lines()
                .firstOrNull { it.trim().matches(Regex("1 OBJE @.+@")) }
                ?.trim()?.substringAfter("@")?.substringBefore("@")
            if (firstObje != null) {
                val route = URLEncoder.encode("/tree/$tree/media/$firstObje", "UTF-8")
                photoUrl = "${siteUrl.trimEnd('/')}/index.php?route=$route"
            }
        }
        val dbg = ""

        return Person(xref, tree, givenName, surname, birthDate, birthPlace, deathDate, deathPlace, gender,
            marriages, parents, children, photoUrl, dbg)
    }
}
