package com.tiago.androidassistant.data

/**
 * Configurações do agente com ferramentas (Configurações → Agente, ADR 0024).
 *
 * **Modo padrão** (out-of-the-box): uma URL base e uma chave (as da Conexão). O modelo
 * desbloqueado é o da Conexão (sugestão `medio`) e o bloqueado é [lockedModel] (`leve`); a chave
 * precisa ter acesso aos dois e aos [mcpServers]. A política do modo bloqueado é aplicada pelo app.
 *
 * **Perfis separados** ([separateProfiles], opt-in): cada estado do aparelho usa o próprio perfil
 * (alias, chave e servidores MCP), para o servidor também restringir o modo bloqueado. A guarda do
 * app continua valendo. Chave de perfil vazia usa a chave da Conexão.
 */
data class AgentSettings(
    /** Desligado: o turno é só texto, como antes das ferramentas (sem `tools` nem instrução de modo). */
    val enabled: Boolean = true,
    val lockedModel: String = DEFAULT_LOCKED_MODEL,
    val mcpServers: List<String> = DEFAULT_MCP_SERVERS,
    val webSearch: Boolean = true,
    /**
     * Escrita reversível (luz, clima, mídia, aspirador, timers) também com o celular bloqueado
     * (ADR 0026). Padrão desligado: o modo bloqueado é só leitura e o resto pede desbloqueio.
     * Ações sensíveis nunca rodam bloqueado.
     */
    val lockedReversibleWrites: Boolean = false,
    val separateProfiles: Boolean = false,
    val lockedProfile: AgentProfileSettings = AgentProfileSettings(DEFAULT_LOCKED_MODEL, mcpServers = DEFAULT_LOCKED_PROFILE_SERVERS),
    val unlockedProfile: AgentProfileSettings = AgentProfileSettings(DEFAULT_UNLOCKED_MODEL, mcpServers = DEFAULT_MCP_SERVERS),
) {
    companion object {
        const val DEFAULT_LOCKED_MODEL = "leve"
        const val DEFAULT_UNLOCKED_MODEL = "medio"
        val DEFAULT_MCP_SERVERS: List<String> = listOf("ha")
        val DEFAULT_LOCKED_PROFILE_SERVERS: List<String> = listOf("ha_leitura")

        /** "ha, ha_leitura" → `[ha, ha_leitura]` (sem vazios nem repetidos). */
        fun parseServers(raw: String): List<String> =
            raw.split(',', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        fun formatServers(servers: List<String>): String = servers.joinToString(", ")
    }
}

/** Perfil avançado de um estado do aparelho; [apiKey] fica decifrada só em memória. */
data class AgentProfileSettings(
    val model: String,
    val apiKey: String = "",
    val mcpServers: List<String> = emptyList(),
) {
    val hasApiKey: Boolean get() = apiKey.isNotEmpty()
}
