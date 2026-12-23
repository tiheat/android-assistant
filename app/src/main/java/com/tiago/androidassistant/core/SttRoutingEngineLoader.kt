package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.FallbackSpeechRecognizer
import com.tiago.androidassistant.audio.stt.RemoteSpeechRecognizer
import com.tiago.androidassistant.audio.stt.RemoteSttCooldown
import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.stt.TranscriptionClient
import com.tiago.androidassistant.audio.stt.TranscriptionConfig
import com.tiago.androidassistant.data.AppSettings
import com.tiago.androidassistant.data.SttMode
import com.tiago.androidassistant.net.CleartextPolicy

/**
 * Escolhe o reconhecedor de cada comando pelas Configurações ([AppSettings.sttMode]),
 * relidas a cada interação (mudar o modo não exige reiniciar a escuta):
 *
 * - [SttMode.ON_DEVICE]: o Whisper do [delegate];
 * - [SttMode.LITELLM] com URL e modelo de áudio válidos: transcrição no servidor com o
 *   Whisper do aparelho de reserva ([FallbackSpeechRecognizer]), carregado só se o servidor
 *   falhar; depois de rede/timeout o remoto fica em pausa por 60 s ([RemoteSttCooldown]) e o
 *   Whisper carrega já junto com a captura;
 * - [SttMode.LITELLM] sem URL válida (ou `http://` em release): cai no aparelho (e registra no log).
 *
 * Os modelos on-device continuam garantidos em [ensureModels]: são a reserva do remoto.
 */
class SttRoutingEngineLoader(
    private val delegate: VoiceEngineLoader,
    private val settings: suspend () -> AppSettings,
    private val transcriptionClient: TranscriptionClient,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
    /** Mesma política do chat: release só aceita URL base HTTPS. */
    private val cleartextPolicy: CleartextPolicy = CleartextPolicy.HttpsOnly,
    /** Pausa do remoto depois de rede/timeout, compartilhada entre os comandos. */
    private val cooldown: RemoteSttCooldown = RemoteSttCooldown(),
) : VoiceEngineLoader by delegate {

    override suspend fun loadRecognizer(): SpeechRecognizer {
        val current = settings()
        val remoteReady = current.usesRemoteStt(cleartextPolicy)
        if (current.sttMode == SttMode.LITELLM && !remoteReady) {
            log("Transcrição pelo LiteLLM sem URL base (HTTPS em release)/modelo válidos: usando a do aparelho", null)
        }
        if (!remoteReady) return delegate.loadRecognizer()
        log("Transcrição pelo LiteLLM (${current.sttModel})", null)
        val remote = RemoteSpeechRecognizer(
            client = transcriptionClient,
            config = TranscriptionConfig(
                baseUrl = current.baseUrl,
                model = current.sttModel,
                apiKey = current.apiKey.ifBlank { null },
            ),
        )
        // Pausa ativa (servidor caiu há pouco): o Whisper já carrega junto com a captura.
        val preloaded = if (cooldown.isActive) delegate.loadRecognizer() else null
        return FallbackSpeechRecognizer(
            primary = remote,
            fallback = { delegate.loadRecognizer() },
            cooldown = cooldown,
            log = log,
            preloaded = preloaded,
        )
    }
}
