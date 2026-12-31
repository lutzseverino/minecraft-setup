# Component releases

Each component has its own version and `CHANGELOG.md`. A plugin or protocol
release never triggers a desktop update. Only the manager is marked **Latest**
on [GitHub](https://github.com/lutzseverino/minecraft-setup/releases).

| Tag | Version file | Published content |
| --- | --- | --- |
| `protocol-v1.2.3` | `protocol/package.json` | Specification, schemas, fixtures and reference validator at the tag |
| `manager-v1.2.3` | `manager/package.json`, Cargo and Tauri [version files](../../manager/docs/development/how-to/publish-a-release.md) | Native installers and signed updates |
| `publisher-v1.2.3` | `publisher/pom.xml` | [Publisher JAR and checksum](../../publisher/docs/development/how-to/publish-a-release.md) |
| `admission-v1.2.3` | `admission/pom.xml` | [Admission JAR and checksum](../../admission/README.md#releases) |

For a protocol release, check the tagged `protocol/` tree and compare the
release notes with its [changelog](../../protocol/CHANGELOG.md). There is no
package registry upload. See [protocol compatibility](../usage/reference/versioning.md).
