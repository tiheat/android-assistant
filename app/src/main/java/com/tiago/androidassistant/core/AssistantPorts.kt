package com.tiago.androidassistant.core

import com.tiago.androidassistant.audio.stt.SpeechRecognizer
import com.tiago.androidassistant.audio.vad.VoiceActivityDetector
import com.tiago.androidassistant.audio.wake.WakeWordDetector
import kotlinx.coroutines.flow.Flow

/**
 * Microfone do assistente (um único `AudioRecord` em produção, fake nos testes).
 * O mesmo microfone alimenta o KWS no [AssistantState.Listening] e o VAD no
 * [AssistantState.Capturing], sem reabrir entre os dois.
 */
interface Microphone {
    /** Falhas de leitura depois de aberto (mensagem legível). */
    val failures: Flow<String>

    /**
     * Abre o microfone e entrega cada bloco (PCM float mono 16 kHz) em [onSamples],
     * na thread de captura (não bloqueie). Lança [MicrophoneException] se não abrir.
     */
    fun start(onSamples: (FloatArray) -> Unit)

    /** Fecha o microfone; ao voltar, [onSamples] não é mais chamado. Idempotente. */
    fun stop()
}

class MicrophoneException(message: String) : Exception(message)

/**
 * Motores on-device por etapa, para a escuta contínua não segurar ~300 MB: só o KWS fica
 * carregado enquanto escuta; VAD e Whisper são criados por interação e fechados ao fim dela.
 *
 * Cada `load*` é seguro sob cancelamento: o que foi criado e não chegou a ser entregue é
 * fechado pelo próprio loader. Quem recebe um motor fecha (close é idempotente).
 */
/**
 * Quando o download dos modelos é permitido.
 *
 * - [ALLOW_METERED]: caminho manual (usuário tocou Iniciar escuta/invocação visível) — baixa
 *   também em rede medida, sem bloquear a UI.
 * - [UNMETERED_ONLY]: restauração/serviço em segundo plano — se faltar modelo e a rede ativa
 *   for medida, não baixa; adia com aviso e nova tentativa (força o download só quando já
 *   estão no disco, que não gasta rede).
 */
enum class ModelDownloadMode {
    ALLOW_METERED,
    UNMETERED_ONLY,
}

interface VoiceEngineLoader {
    /**
     * Garante todos os modelos no disco (baixa o que faltar). [onProgress]: fração do
     * download em 0..1, ou `null` enquanto verifica/carrega.
     */
    suspend fun ensureModels(
        onProgress: (Float?) -> Unit,
        downloadMode: ModelDownloadMode = ModelDownloadMode.ALLOW_METERED,
    )

    /** `true` se algum modelo ainda falta no disco (precisaria baixar). */
    fun requiresDownload(): Boolean

    /** KWS "Hey Jarvis" (residente durante a escuta contínua). */
    suspend fun loadWake(): WakeWordDetector

    /** Silero VAD (leve) para a captura de um comando. */
    suspend fun loadVad(): VoiceActivityDetector

    /** Whisper (~100 MB nativos) para transcrever um comando. */
    suspend fun loadRecognizer(): SpeechRecognizer

    /**
     * Reconhecedor **do aparelho**, mesmo com a transcrição pelo servidor ligada: o "sim"/"não" da
     * confirmação por voz é reconhecido localmente (ADR 0026). Padrão: [loadRecognizer] (o loader
     * on-device); quem roteia para o servidor delega ao loader do aparelho.
     */
    suspend fun loadLocalRecognizer(): SpeechRecognizer = loadRecognizer()
}

/** Foco de áudio durante a interação (abaixa música/vídeo de outros apps). */
interface AudioFocus {
    /**
     * Pede o foco; devolve `false` se o sistema recusou (ex.: ligação em curso) e então
     * não se deve tocar áudio. [onLost] é chamado se outro app tomar o foco depois.
     */
    fun acquire(onLost: () -> Unit): Boolean

    fun release()

    object None : AudioFocus {
        override fun acquire(onLost: () -> Unit) = true
        override fun release() = Unit
    }
}

/** Sinais sonoros curtos do loop de voz. */
interface AudioCues {
    /** "Estou ouvindo", logo depois da wake word. */
    fun onWake()

    /** A interação falhou (LLM, configuração, nada ouvido…): o aviso não fica mudo. */
    fun onError()

    object None : AudioCues {
        override fun onWake() = Unit
        override fun onError() = Unit
    }
}

/**
 * Mantém a CPU acordada durante uma interação (tela apagada, microfone fechado).
 * Idempotente: [acquire] repetido não empilha; [release] sem posse não faz nada.
 */
interface CpuWakeLock {
    fun acquire()
    fun release()

    object None : CpuWakeLock {
        override fun acquire() = Unit
        override fun release() = Unit
    }
}

/**
 * Estado de bloqueio do aparelho, consultado a cada interação. Com o aparelho bloqueado
 * (ou a tela apagada) qualquer pessoa pode falar com o painel sobre a tela de bloqueio, então
 * a conversa anterior não vai ao LLM (ver [AssistantController]).
 */
interface DeviceLock {
    fun isLocked(): Boolean

    /**
     * Identifica o período de bloqueio atual: muda a cada desbloqueio real
     * (`ACTION_USER_PRESENT`) e a cada tela apagada (`ACTION_SCREEN_OFF`). Trocas feitas num
     * período bloqueado não passam para o próximo, mesmo sem nenhuma interação desbloqueada
     * ou fechamento do painel no meio.
     */
    fun lockPeriod(): Long

    companion object {
        /** Só para testes (JVM/instrumentados): aparelho sempre desbloqueado. Produção usa `KeyguardDeviceLock`. */
        val Unlocked: DeviceLock = object : DeviceLock {
            override fun isLocked() = false
            override fun lockPeriod() = 0L
        }
    }
}
