package com.tiago.androidassistant.ui.settings

import androidx.annotation.StringRes
import com.tiago.androidassistant.R
import com.tiago.androidassistant.data.ListeningMode
import com.tiago.androidassistant.data.SettingsFieldError
import com.tiago.androidassistant.data.SettingsValidator
import com.tiago.androidassistant.llm.LlmException
import com.tiago.androidassistant.llm.ModelCategory
import com.tiago.androidassistant.net.CleartextPolicy
import com.tiago.androidassistant.net.OpenAiEndpoints
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Páginas de Configurações (docs/design/configuracoes.md §3). [parent] é para onde o voltar sobe;
 * Perfis separados é subpágina do Agente e salva junto com ele.
 */
enum class SettingsPage(val parent: SettingsPage?) {
    HUB(null),
    CONNECTION(HUB),
    VOICE(HUB),
    AGENT(HUB),
    PROFILES(AGENT),
    SYSTEM(HUB),
    APPEARANCE(HUB),
    ABOUT(HUB),
    ;

    /** Página com rascunho e rodapé Salvar (Sistema e Aparência valem na hora). */
    val savable: Boolean get() = this == CONNECTION || this == VOICE || this == AGENT || this == PROFILES

    /** Dona do rascunho e da mensagem de resultado (Perfis usa a do Agente). */
    val owner: SettingsPage get() = if (this == PROFILES) AGENT else this

    /** Linha do hub que fica marcada em duas colunas. */
    val hubRow: SettingsPage get() = if (this == PROFILES) AGENT else this

    companion object {
        /** Rota `settings?page=…` (ex.: o aviso "Abrir configurações" abre direto a Conexão). */
        fun fromKey(key: String?): SettingsPage = entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: HUB

        /** Páginas com rascunho, na ordem do hub. */
        val drafts: List<SettingsPage> = listOf(CONNECTION, VOICE, AGENT)
    }
}

/** Campos de modelo (§5.2), cada um com a categoria do pré-filtro e a página dona. */
enum class ModelField(val category: ModelCategory, val page: SettingsPage) {
    CONNECTION(ModelCategory.CHAT, SettingsPage.CONNECTION),
    TTS(ModelCategory.TTS, SettingsPage.VOICE),
    STT(ModelCategory.STT, SettingsPage.VOICE),
    LOCKED(ModelCategory.CHAT, SettingsPage.AGENT),
    PROFILE_LOCKED(ModelCategory.CHAT, SettingsPage.AGENT),
    PROFILE_UNLOCKED(ModelCategory.CHAT, SettingsPage.AGENT),
}

/** Falha mapeada para o resumo curto da área de resultado (§5.1) e os dados técnicos dos Detalhes. */
data class ResultFailure(
    @StringRes val summary: Int,
    val summaryArg: Int? = null,
    /** Nome da classe do erro (ex.: `LlmException.Http`), nunca a mensagem crua. */
    val errorType: String,
    val status: Int? = null,
    /** Erro de rede com a permissão de rede local negada: oferece "Abrir ajustes". */
    val localNetwork: Boolean = false,
)

/** Mapeamentos puros de erro → mensagem (testáveis na JVM). */
object SettingsResults {
    /** Segundos do prazo do Testar conexão/transcrição, para a mensagem de tempo esgotado. */
    const val TEST_TIMEOUT_S = 30

    fun errorType(e: Throwable): String = when (e) {
        is LlmException -> "LlmException.${e.javaClass.simpleName}"
        else -> e.javaClass.simpleName
    }

    /** Testar conexão, listar modelos e testar transcrição (com o 404 próprio da transcrição). */
    fun failure(e: Throwable, localNetworkBlocked: Boolean, transcription: Boolean = false, timeoutS: Int = TEST_TIMEOUT_S): ResultFailure {
        val type = errorType(e)
        if (localNetworkBlocked && (e is LlmException.Network || e is LlmException.Timeout)) {
            return ResultFailure(R.string.settings_result_local_network, errorType = type, localNetwork = true)
        }
        return when (e) {
            is LlmException.Http -> {
                val summary = when {
                    e.isBudgetExceeded -> R.string.settings_result_budget
                    e.status == 401 || e.status == 403 -> R.string.settings_result_key_refused
                    e.status == 404 -> if (transcription) R.string.settings_result_stt_not_found else R.string.settings_result_model_not_found
                    e.status == 429 -> R.string.settings_result_rate_limit
                    e.status in 500..599 -> R.string.settings_result_server_error
                    else -> R.string.settings_result_http_other
                }
                ResultFailure(summary, summaryArg = if (summary == R.string.settings_result_http_other) e.status else null, errorType = type, status = e.status)
            }
            is LlmException.Timeout -> ResultFailure(R.string.settings_result_timeout, summaryArg = timeoutS, errorType = type)
            is LlmException.Network -> ResultFailure(R.string.settings_result_network, errorType = type)
            is LlmException.Protocol, is LlmException.Stream -> ResultFailure(R.string.settings_result_protocol, errorType = type)
            else -> ResultFailure(R.string.settings_result_protocol, errorType = type)
        }
    }

    /** Resumo da validação da Conexão (o erro fica também no campo). */
    @StringRes
    fun validationSummary(baseUrlError: SettingsFieldError?, modelError: SettingsFieldError?): Int? = when {
        baseUrlError == SettingsFieldError.CLEARTEXT_NOT_ALLOWED -> R.string.settings_result_fix_url_https
        baseUrlError != null -> R.string.settings_result_fix_url
        modelError != null -> R.string.settings_result_fix_model
        else -> null
    }

    /**
     * Host e rota do endpoint, sem query, sem credencial e sem esquema (ex.:
     * `litellm.casa.lan/v1/chat/completions`). Fica só na tela, nunca em log.
     */
    fun endpoint(baseUrl: String, path: String, policy: CleartextPolicy, underV1: Boolean = true): String? =
        OpenAiEndpoints.resolve(baseUrl, path, policy, underV1)?.toHttpUrlOrNull()?.let { url ->
            val port = if (url.port == 443 || url.port == 80) "" else ":${url.port}"
            url.host + port + url.encodedPath
        }

    /** Texto dos Detalhes: uma linha *rótulo: valor* por item; nada de chave nem corpo HTTP. */
    fun details(lines: List<Pair<String, String?>>): String =
        lines.filter { !it.second.isNullOrBlank() }.joinToString("\n") { "${it.first}: ${it.second}" }
}

/** Estado da Conexão para o hub. */
enum class ConnectionStatus { EMPTY, INVALID, OK }

/** Avisos de Sistema e permissões contados no selo do hub. */
enum class SystemWarning { BATTERY, ROLE, FULL_SCREEN }

object HubStatus {
    fun connection(baseUrl: String, policy: CleartextPolicy): ConnectionStatus = when (SettingsValidator.validateBaseUrl(baseUrl, policy)) {
        null -> ConnectionStatus.OK
        SettingsFieldError.REQUIRED -> ConnectionStatus.EMPTY
        else -> ConnectionStatus.INVALID
    }

    fun host(baseUrl: String): String? = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()?.host

    /**
     * Avisos: bateria otimizada só conta no modo Sempre (o único que depende dela); assistente
     * padrão inativo quando o Android suporta; tela cheia bloqueada só quando o app não é o padrão.
     */
    fun systemWarnings(
        mode: ListeningMode,
        ignoringBattery: Boolean,
        roleSupported: Boolean,
        isDefaultAssistant: Boolean,
        fullScreenBlocked: Boolean,
    ): List<SystemWarning> = buildList {
        if (mode == ListeningMode.ALWAYS && !ignoringBattery) add(SystemWarning.BATTERY)
        if (roleSupported && !isDefaultAssistant) add(SystemWarning.ROLE)
        if (!isDefaultAssistant && fullScreenBlocked) add(SystemWarning.FULL_SCREEN)
    }
}
