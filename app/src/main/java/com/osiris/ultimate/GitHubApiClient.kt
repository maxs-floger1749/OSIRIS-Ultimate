package com.osiris.ultimate

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.CharacterCodingException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal fun decodeUtf8Strict(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: CharacterCodingException) {
    throw GitHubApiException("Данные содержат некорректный UTF-8 и не могут быть безопасно прочитаны.")
}

internal data class GitHubRepository(val fullName: String, val private: Boolean, val defaultBranch: String)
internal data class GitHubFileEntry(val path: String, val type: String, val size: Int)
internal data class GitHubFileContent(val path: String, val content: String, val size: Int)

internal fun interface GitHubHttpTransport {
    fun get(url: String, token: String?): String
}

internal class UrlConnectionGitHubTransport(
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) : GitHubHttpTransport {
    override fun get(url: String, token: String?): String {
        val connection = connectionFactory(URL(url)).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "OSIRIS-Android")
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = connection.responseCode
            if (code in 300..399) {
                throw GitHubApiException("GitHub вернул перенаправление; запрос отклонён для защиты токена.")
            }
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) throw GitHubApiException("Ответ GitHub превышает лимит 2 МиБ.")
                    output.write(buffer, 0, count)
                }
                decodeUtf8Strict(output.toByteArray())
            }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
                throw GitHubApiException(when (code) {
                    401 -> "GitHub отклонил токен. Проверьте его и разрешения."
                    403 -> "GitHub ограничил доступ (403). Проверьте права токена или лимит запросов."
                    404 -> "Репозиторий или файл не найден либо недоступен."
                    429 -> "GitHub временно ограничил частоту запросов."
                    else -> "Ошибка GitHub HTTP $code${message.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()}"
                })
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    companion object { const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 }
}

internal class GitHubApiException(message: String) : Exception(message)

/** Strictly read-only GitHub REST API surface. */
internal class GitHubApiClient(
    private val transport: GitHubHttpTransport,
    private val tokenProvider: () -> String? = { null },
    private val apiBase: String = "https://api.github.com"
) {
    fun verifyToken(token: String): String {
        require(token.isNotBlank()) { "Токен пуст." }
        val user = JSONObject(transport.get("$apiBase/user", token))
        return user.optString("login").takeIf { it.isNotBlank() }
            ?: throw GitHubApiException("GitHub не вернул имя пользователя для токена.")
    }

    fun listRepositories(): List<GitHubRepository> {
        val token = tokenProvider()
        require(!token.isNullOrBlank()) { "Для списка ваших репозиториев подключите GitHub: /github connect." }
        val repositories = mutableListOf<GitHubRepository>()
        for (page in 1..MAX_REPOSITORY_PAGES) {
            val json = JSONArray(transport.get("$apiBase/user/repos?per_page=$REPOSITORIES_PER_PAGE&sort=updated&page=$page", token))
            for (index in 0 until json.length()) {
                val item = json.getJSONObject(index)
                repositories += GitHubRepository(item.getString("full_name"), item.optBoolean("private"), item.optString("default_branch", "main"))
            }
            if (json.length() < REPOSITORIES_PER_PAGE) break
        }
        return repositories
    }

    fun listTree(owner: String, repo: String, branch: String? = null): List<GitHubFileEntry> {
        validateRepo(owner, repo)
        val selectedBranch = branch?.takeIf { it.isNotBlank() } ?: JSONObject(
            transport.get("$apiBase/repos/$owner/$repo", tokenProvider())
        ).optString("default_branch", "main")
        val branchInfo = JSONObject(
            transport.get("$apiBase/repos/$owner/$repo/branches/${encodePath(selectedBranch)}", tokenProvider())
        )
        val treeSha = branchInfo.getJSONObject("commit").getJSONObject("commit").getJSONObject("tree").getString("sha")
        val tree = JSONObject(transport.get("$apiBase/repos/$owner/$repo/git/trees/$treeSha?recursive=1", tokenProvider()))
        if (tree.optBoolean("truncated")) throw GitHubApiException("Дерево репозитория обрезано GitHub. Уточните ветку или путь.")
        val entries = tree.optJSONArray("tree") ?: JSONArray()
        if (entries.length() > MAX_TREE_ENTRIES) throw GitHubApiException("В репозитории слишком много файлов для одного просмотра.")
        return (0 until entries.length()).map { i ->
            val item = entries.getJSONObject(i)
            GitHubFileEntry(item.optString("path"), item.optString("type"), item.optInt("size"))
        }
    }

    fun readFile(owner: String, repo: String, path: String, branch: String? = null): GitHubFileContent {
        validateRepo(owner, repo)
        require(path.isNotBlank() && path.length <= 500 && !path.startsWith("/") &&
            path.split('/').none { it == ".." || it.isBlank() }) { "Некорректный путь файла." }
        val ref = branch?.takeIf { it.isNotBlank() }?.let { "&ref=${encodePath(it)}" }.orEmpty()
        val encodedPath = path.split('/').joinToString("/") { encodePath(it) }
        val item = JSONObject(transport.get("$apiBase/repos/$owner/$repo/contents/$encodedPath?per_page=1$ref", tokenProvider()))
        val size = item.optInt("size")
        if (size > MAX_FILE_BYTES) throw GitHubApiException("Файл превышает лимит 256 КиБ.")
        if (item.optString("encoding") != "base64") throw GitHubApiException("GitHub вернул неподдерживаемый формат файла.")
        val encoded = item.getString("content").replace("\n", "").replace("\r", "")
        val bytes = try { Base64.decode(encoded, Base64.DEFAULT) } catch (_: IllegalArgumentException) {
            throw GitHubApiException("Не удалось декодировать содержимое файла.")
        }
        if (bytes.size > MAX_FILE_BYTES) throw GitHubApiException("Файл превышает лимит 256 КиБ.")
        val content = decodeUtf8Strict(bytes)
        return GitHubFileContent(item.optString("path", path), content, bytes.size)
    }

    private fun validateRepo(owner: String, repo: String) {
        require(owner.matches(Regex("[A-Za-z0-9-]{1,39}")) && repo.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) {
            "Некорректный владелец или имя репозитория."
        }
    }

    private fun encodePath(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        const val REPOSITORIES_PER_PAGE = 100
        const val MAX_REPOSITORY_PAGES = 5
        const val MAX_TREE_ENTRIES = 5000
        const val MAX_FILE_BYTES = 256 * 1024
    }
}
