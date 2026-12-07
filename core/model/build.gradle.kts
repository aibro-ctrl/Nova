import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// :core-model — записи домена (заметки, задачи, напоминания, расходы, повторения).
// Отдельный модуль без единой зависимости: его видят все клиенты, и он не тянет за собой
// ни базы, ни сети, ни AI — поэтому сборка модели мгновенная, а границы видны по зависимостям.
plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}
