// O AGP 9.5.3 traz o Bouncy Castle 1.80.2 no classpath de build (assinatura), com vulnerabilidades
// high/critical corrigidas no 1.85. Força a versão do catálogo até o AGP atualizar (ADR 0033).
buildscript {
    dependencies {
        constraints {
            classpath(libs.bouncycastle.bcprov)
            classpath(libs.bouncycastle.bcpkix)
            classpath(libs.bouncycastle.bcutil)
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.sentry.android) apply false
}
