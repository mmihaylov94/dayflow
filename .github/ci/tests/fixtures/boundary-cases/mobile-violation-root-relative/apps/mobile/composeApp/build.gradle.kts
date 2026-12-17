kotlin {
    sourceSets.commonMain.configure {
        kotlin.srcDir(rootDir.resolve("apps/mobile/../backend/src"))
    }
}
