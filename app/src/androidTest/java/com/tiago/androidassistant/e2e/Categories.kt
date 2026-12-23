package com.tiago.androidassistant.e2e

/**
 * Categorias dos testes instrumentados (filtradas pelo `AndroidJUnitRunner`):
 *
 * - [Smoke]: subconjunto rápido e estável, roda em todo PR/push no emulador
 *   (`mise run e2e-smoke`; runner `-e annotation com.tiago.androidassistant.e2e.Smoke`).
 * - [Full]: suíte completa do emulador, nightly em matriz de API (`mise run e2e-full`; runner
 *   `-e notAnnotation com.tiago.androidassistant.e2e.DeviceOnly`, ou seja, Smoke + Full).
 * - [DeviceOnly]: precisa de aparelho físico (áudio real, ARM, bateria) ou mexe em estado que
 *   o CI não tem; só `mise run e2e-device` (Galaxy A32, `-e deviceOnly true`).
 *
 * Toda classe em `src/androidTest` tem exatamente uma categoria na classe (pode ter um método
 * [Smoke] numa classe [Full]); `E2eCatalogTest` (JVM) confere isso e o catálogo em
 * `docs/e2e-roteiro-device.md`.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Smoke

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Full

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class DeviceOnly
