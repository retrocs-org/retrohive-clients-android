// Versions in one place, applied in the module.
//
// AGP 8.7 because compileSdk is 35, and Play requires targeting 35 for any
// upload since 31 August 2025. AGP 8.5 refuses to compile against 35 outright -
// so the Play requirement drags the whole toolchain forward, and raising
// targetSdk on its own would have broken the build rather than satisfied
// anybody.
//
// Kotlin stays on 1.9.24 and the Compose compiler on 1.5.14: those two are
// matched to each other, and AGP does not constrain them. Moving Kotlin is a
// separate change with its own compile risk, and this one is already unverified
// here - there is no Android SDK in this environment, so the first real check of
// these versions is `make publish-all`.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "1.9.24" apply false
}
