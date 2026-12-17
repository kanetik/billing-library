# Installation

The library is published to Maven Central as `com.kanetik.billing:billing`.

## Kotlin DSL (`build.gradle.kts`)

```kotlin
dependencies {
    implementation("com.kanetik.billing:billing:0.1.6")
}
```

## Groovy DSL (`build.gradle`)

```groovy
dependencies {
    implementation 'com.kanetik.billing:billing:0.1.6'
}
```

## Version catalog (`gradle/libs.versions.toml`)

```toml
[versions]
kanetik-billing = "0.1.6"

[libraries]
kanetik-billing = { module = "com.kanetik.billing:billing", version.ref = "kanetik-billing" }
```

Then in your module's `build.gradle.kts`:

```kotlin
dependencies {
    implementation(libs.kanetik.billing)
}
```

## Maven

```xml
<dependency>
    <groupId>com.kanetik.billing</groupId>
    <artifactId>billing</artifactId>
    <version>0.1.6</version>
</dependency>
```

## Requirements

- **`minSdk = 23`** — PBL 8.1's floor (unchanged through PBL 9).
- **Play Billing Library comes with it.** The library exposes `com.android.billingclient:billing-ktx` as an `api` dependency, so you don't declare it yourself; each release's PBL version is in the [changelog](https://github.com/kanetik/billing-library/blob/main/CHANGELOG.md). If your app declares `billing-ktx` too, Gradle resolves the higher of the two versions: one older than the library's is overridden, and one newer runs the library against a PBL it was not released with. Removing your own declaration keeps them in step.
- **JVM target 11** — produced AAR targets JDK 11 bytecode. Your app can build with any newer JDK (the Gradle daemon needs JDK 17+ for Gradle 9.x compatibility, but that's a build-time concern, not a target).
- **AndroidX** — required. The library uses `androidx.lifecycle.*`, and PBL 9's blocked-Play-Store handling needs `androidx.core` ≥ 1.9 (already brought in transitively at `1.19.1`, so consumer apps typically don't need to add this explicitly).

## Verify the integration

After adding the dependency and syncing Gradle, `import com.kanetik.billing.BillingRepositoryCreator` in any Kotlin file. If your IDE resolves it, you're set. The [Quick start](quick-start.md) is the next step.
