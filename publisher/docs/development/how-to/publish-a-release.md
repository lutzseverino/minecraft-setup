# Publish A Plugin Release

`publisher-v<version>` matches the project version in `pom.xml`. The release
contains exactly `MinecraftSetupPublisher-<version>.jar` and its `.sha256` file.
The JAR includes the schemas from `../protocol/schema`.

Download both files to the same directory and run
`sha256sum --check MinecraftSetupPublisher-<version>.jar.sha256` with the
released version. Start a clean Paper test server with the JAR and confirm
`/setuppublisher status` reports the expected configuration.
