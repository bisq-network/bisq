# Dependency Signature Report

Generated from `gradle/verification-metadata.xml` after resolving 462 configurations of this build and of the included builds build-logic, tor, tor/build-logic.

Signer metadata is loaded from `gradle/verification-keyring.keys`; names and emails come from the first OpenPGP user ID, and creation dates come from the public key packet.

Checksum fallback review rationales are loaded from `gradle/dependency-checksum-fallback-allowlist.tsv`.

Refresh the metadata before regenerating this report, following [gradle/README.md](../gradle/README.md#verifying-and-refreshing-build-dependencies), including its bootstrap step if configuration fails for missing metadata.

In `gradle/verification-metadata.xml`, change `<key-servers enabled="false"/>` to `<key-servers enabled="true"/>` before refreshing:

```bash
./gradlew refreshDependencyVerificationKeyring
./gradlew resolveAndVerifyDependencies --write-verification-metadata pgp,sha256 --export-keys
```

Restore `<key-servers enabled="false"/>` after `<keyring-format>` (metadata writing removes the setting), and review changes to `gradle/verification-metadata.xml` and `gradle/verification-keyring.keys`. Then verify and regenerate the report:

```bash
./gradlew resolveAndVerifyDependencies
./gradlew verifyDependencySignaturePolicy
./gradlew dependencySignatureReport
```

## Summary

| Metric | Count |
| --- | ---: |
| Resolved external modules | 212 |
| Modules with PGP-signed artifacts only | 203 |
| Modules using checksum fallback only | 9 |
| Modules with mixed signed/checksum-only artifacts | 0 |
| Modules missing verification metadata | 0 |
| Verified artifacts | 450 |
| PGP-signed artifacts | 431 |
| Checksum-fallback artifacts | 19 |
| Signer keys found in exported keyring | 70 / 70 |
| Signer keys with name or email | 50 / 70 |
| Signer keys with creation date | 70 / 70 |

## Handling Transitive Dependencies

Treat transitive dependencies the same as direct dependencies. Gradle verifies the resolved artifact graph, so a transitive artifact with a published signature should be PGP-verified, and an unsigned transitive artifact should keep an explicit SHA-256 checksum fallback. Review metadata changes separately when dependency versions change, especially new trusted keys and new checksum-only artifacts.

## Checksum Fallback Dependencies

| Dependency | Scope | Checksum-only artifacts and review rationale |
| --- | --- | --- |
| `aopalliance:aopalliance:1.0` | transitive | `aopalliance-1.0.jar`<br>Legacy Maven Central artifact without published detached signatures.<br><br>`aopalliance-1.0.pom`<br>Legacy Maven Central artifact without published detached signatures. |
| `bisq-network:sandy:1.2.0` | direct | `sandy-1.2.0-aarch64-apple-darwin.tar.gz`<br>sandy release archive has no detached signature; pinned by SHA-256, and verifySandyArchive checks it against the release SHA256SUMS signed by the pinned key.<br><br>`sandy-1.2.0-aarch64-unknown-linux-musl.tar.gz`<br>sandy release archive has no detached signature; pinned by SHA-256, and verifySandyArchive checks it against the release SHA256SUMS signed by the pinned key.<br><br>`sandy-1.2.0-x86_64-apple-darwin.tar.gz`<br>sandy release archive has no detached signature; pinned by SHA-256, and verifySandyArchive checks it against the release SHA256SUMS signed by the pinned key.<br><br>`sandy-1.2.0-x86_64-pc-windows-msvc.zip`<br>sandy release archive has no detached signature; pinned by SHA-256, and verifySandyArchive checks it against the release SHA256SUMS signed by the pinned key.<br><br>`sandy-1.2.0-x86_64-unknown-linux-musl.tar.gz`<br>sandy release archive has no detached signature; pinned by SHA-256, and verifySandyArchive checks it against the release SHA256SUMS signed by the pinned key. |
| `com.github.bisq-network:bitcoinj:6c32c0629d4ac7ecc95889eb1a46fa0d77a4e15a` | direct | `bitcoinj-6c32c0629d4ac7ecc95889eb1a46fa0d77a4e15a.jar`<br>Bisq-maintained JitPack fork pinned to an immutable commit.<br><br>`bitcoinj-6c32c0629d4ac7ecc95889eb1a46fa0d77a4e15a.module`<br>Bisq-maintained JitPack fork pinned to an immutable commit. |
| `com.github.bisq-network:jsonrpc4j:1.6.0.bisq.1` | direct | `jsonrpc4j-1.6.0.bisq.1.jar`<br>Bisq-maintained JitPack fork pinned to a reviewed Bisq release version.<br><br>`jsonrpc4j-1.6.0.bisq.1.module`<br>Bisq-maintained JitPack fork pinned to a reviewed Bisq release version. |
| `com.google.protobuf:com.google.protobuf.gradle.plugin:0.9.5` | direct | `com.google.protobuf.gradle.plugin-0.9.5.pom`<br>Gradle plugin marker POM without a published detached signature; implementation module is PGP signed. |
| `javax.inject:javax.inject:1` | transitive | `javax.inject-1.jar`<br>Legacy Maven Central artifact without published detached signatures.<br><br>`javax.inject-1.pom`<br>Legacy Maven Central artifact without published detached signatures. |
| `net.jcip:jcip-annotations:1.0` | transitive | `jcip-annotations-1.0.jar`<br>Legacy Maven Central artifact without published detached signatures.<br><br>`jcip-annotations-1.0.pom`<br>Legacy Maven Central artifact without published detached signatures. |
| `org.gradle.kotlin.kotlin-dsl:org.gradle.kotlin.kotlin-dsl.gradle.plugin:6.2.0` | direct | `org.gradle.kotlin.kotlin-dsl.gradle.plugin-6.2.0.pom`<br>Gradle plugin marker POM without a published detached signature; implementation module is separately verified. |
| `org.openjfx:javafx-plugin:0.1.0` | direct | `javafx-plugin-0.1.0.jar`<br>Gradle plugin artifact without published detached signatures; checksums are reviewed.<br><br>`javafx-plugin-0.1.0.module`<br>Gradle plugin metadata without published detached signatures; checksums are reviewed. |

## Full Resolved Dependency Inventory

| Dependency | Scope | Status | Artifacts | Signer key and metadata |
| --- | --- | --- | ---: | --- |
| `aopalliance:aopalliance:1.0` | transitive | checksum fallback | 0 signed / 2 checksum | - |
| `bisq-network:sandy:1.2.0` | direct | checksum fallback | 0 signed / 5 checksum | - |
| `ch.qos.logback:logback-classic:1.5.32` | direct | PGP signed | 2 signed / 0 checksum | `60200AC4AE761F1614D6C46766D68DAA073BE985`<br>Ceki Gulcu<br>`ceki@qos.ch`<br>created 2022-08-08 |
| `ch.qos.logback:logback-core:1.5.32` | direct | PGP signed | 2 signed / 0 checksum | `60200AC4AE761F1614D6C46766D68DAA073BE985`<br>Ceki Gulcu<br>`ceki@qos.ch`<br>created 2022-08-08 |
| `com.fasterxml.jackson.core:jackson-annotations:2.21` | direct | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson.core:jackson-core:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson.core:jackson-core:2.21.2` | direct | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson.core:jackson-databind:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson.core:jackson-databind:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.jakarta.rs:jackson-jakarta-rs-base:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.jakarta.rs:jackson-jakarta-rs-base:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.jakarta.rs:jackson-jakarta-rs-json-provider:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.jakarta.rs:jackson-jakarta-rs-json-provider:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.module:jackson-module-jakarta-xmlbind-annotations:2.21.1` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson.module:jackson-module-jakarta-xmlbind-annotations:2.21.2` | transitive | PGP signed | 2 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13 |
| `com.fasterxml.jackson:jackson-bom:2.21.1` | transitive | PGP signed | 1 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.fasterxml.jackson:jackson-bom:2.21.2` | transitive | PGP signed | 1 signed / 0 checksum | `28118C070CB22A0175A2E8D43D12CA2AC19F3181`<br>Tatu Saloranta (cowtowncoder)<br>`tatu.saloranta@iki.fi`<br>created 2022-08-13<br><br>`6214760097DC5CFAD0175AC2C9FBAA83A8753994`<br>created 2016-07-26 |
| `com.github.bisq-network:bitcoinj:6c32c0629d4ac7ecc95889eb1a46fa0d77a4e15a` | direct | checksum fallback | 0 signed / 2 checksum | - |
| `com.github.bisq-network:jsonrpc4j:1.6.0.bisq.1` | direct | checksum fallback | 0 signed / 2 checksum | - |
| `com.google.android:annotations:4.1.1.4` | transitive | PGP signed | 2 signed / 0 checksum | `0F07D1201BDDAB67CFB84EB479752DB6C966F0B8`<br>Rob Manning<br>`robert.m.manning@gmail.com`<br>created 2009-08-28 |
| `com.google.api.grpc:proto-google-common-protos:2.64.1` | transitive | PGP signed | 2 signed / 0 checksum | `47504B76CF89C15C0512D9AFE16AB52D79FD224F`<br>Google Api Client Libraries (Releases)<br>`google-api-client-libraries@google.com`<br>created 2013-04-30 |
| `com.google.code.findbugs:jsr305:3.0.2` | direct | PGP signed | 2 signed / 0 checksum | `7616EB882DAF57A11477AAF559A252FB1199D873`<br>created 2015-03-12 |
| `com.google.code.gson:gson:2.11.0` | transitive | PGP signed | 2 signed / 0 checksum | `9E84765A7AA3E3D3D5598A408E3F0DE7AE354651`<br>Jesse Wilson<br>`jwilson@squareup.com`<br>created 2014-03-18<br><br>`C7BE5BCC9FEC15518CFDA882B0F3710FA64900E7`<br>Éamonn McManus<br>`eamonn@mcmanus.net`<br>created 2016-06-10 |
| `com.google.code.gson:gson:2.13.2` | transitive | PGP signed | 2 signed / 0 checksum | `9E84765A7AA3E3D3D5598A408E3F0DE7AE354651`<br>Jesse Wilson<br>`jwilson@squareup.com`<br>created 2014-03-18<br><br>`C7BE5BCC9FEC15518CFDA882B0F3710FA64900E7`<br>Éamonn McManus<br>`eamonn@mcmanus.net`<br>created 2016-06-10 |
| `com.google.code.gson:gson:2.14.0` | direct | PGP signed | 2 signed / 0 checksum | `9E84765A7AA3E3D3D5598A408E3F0DE7AE354651`<br>Jesse Wilson<br>`jwilson@squareup.com`<br>created 2014-03-18<br><br>`C7BE5BCC9FEC15518CFDA882B0F3710FA64900E7`<br>Éamonn McManus<br>`eamonn@mcmanus.net`<br>created 2016-06-10 |
| `com.google.errorprone:error_prone_annotations:2.27.0` | transitive | PGP signed | 2 signed / 0 checksum | `EE0CA873074092F806F59B65D364ABAA39A47320`<br>Liam Miller-Cushon (Error Prone releases)<br>`cushon@google.com`<br>created 2022-01-28 |
| `com.google.errorprone:error_prone_annotations:2.47.0` | transitive | PGP signed | 2 signed / 0 checksum | `EE0CA873074092F806F59B65D364ABAA39A47320`<br>Liam Miller-Cushon (Error Prone releases)<br>`cushon@google.com`<br>created 2022-01-28 |
| `com.google.errorprone:error_prone_annotations:2.48.0` | transitive | PGP signed | 2 signed / 0 checksum | `EE0CA873074092F806F59B65D364ABAA39A47320`<br>Liam Miller-Cushon (Error Prone releases)<br>`cushon@google.com`<br>created 2022-01-28 |
| `com.google.errorprone:error_prone_annotations:2.49.0` | transitive | PGP signed | 2 signed / 0 checksum | `EE0CA873074092F806F59B65D364ABAA39A47320`<br>Liam Miller-Cushon (Error Prone releases)<br>`cushon@google.com`<br>created 2022-01-28 |
| `com.google.gradle:osdetector-gradle-plugin:1.7.3` | transitive | PGP signed | 2 signed / 0 checksum | `1DBB44E80F61493D6369B5FB95C15058A5EDA4F1`<br>Eric Anderson (Maven Central)<br>`ejona@google.com`<br>created 2015-03-17 |
| `com.google.guava:failureaccess:1.0.3` | transitive | PGP signed | 2 signed / 0 checksum | `BDB5FA4FE719D787FB3D3197F6D4A1D411E9D1AE`<br>Christopher Povirk<br>`cpovirk@google.com`<br>created 2012-02-16 |
| `com.google.guava:guava:33.6.0-jre` | direct | PGP signed | 2 signed / 0 checksum | `BDB5FA4FE719D787FB3D3197F6D4A1D411E9D1AE`<br>Christopher Povirk<br>`cpovirk@google.com`<br>created 2012-02-16 |
| `com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava` | transitive | PGP signed | 2 signed / 0 checksum | `BDB5FA4FE719D787FB3D3197F6D4A1D411E9D1AE`<br>Christopher Povirk<br>`cpovirk@google.com`<br>created 2012-02-16 |
| `com.google.inject:guice:6.0.0` | direct | PGP signed | 2 signed / 0 checksum | `56CEE778E1531BD70ECB0F47BEC27E87C49F2E2B`<br>Sam Berlin<br>`sameb@google.com`<br>created 2023-04-27 |
| `com.google.j2objc:j2objc-annotations:3.1` | transitive | PGP signed | 2 signed / 0 checksum | `C3259D20DAEC4ACE6D57CC83340B090F727518D8`<br>Thomas Ball<br>`tball@google.com`<br>created 2025-08-13 |
| `com.google.protobuf:com.google.protobuf.gradle.plugin:0.9.5` | direct | checksum fallback | 0 signed / 1 checksum | - |
| `com.google.protobuf:protobuf-gradle-plugin:0.9.5` | transitive | PGP signed | 2 signed / 0 checksum | `1A55F091AD28C07F831FA44D7905DE25C78AD456`<br>created 2023-07-10<br><br>`1DBB44E80F61493D6369B5FB95C15058A5EDA4F1`<br>Eric Anderson (Maven Central)<br>`ejona@google.com`<br>created 2015-03-17 |
| `com.google.protobuf:protobuf-java:3.25.8` | direct | PGP signed | 2 signed / 0 checksum | `1A55F091AD28C07F831FA44D7905DE25C78AD456`<br>created 2023-07-10<br><br>`1DBB44E80F61493D6369B5FB95C15058A5EDA4F1`<br>Eric Anderson (Maven Central)<br>`ejona@google.com`<br>created 2015-03-17 |
| `com.google.protobuf:protobuf-java:3.25.9` | transitive | PGP signed | 2 signed / 0 checksum | `1A55F091AD28C07F831FA44D7905DE25C78AD456`<br>created 2023-07-10<br><br>`1DBB44E80F61493D6369B5FB95C15058A5EDA4F1`<br>Eric Anderson (Maven Central)<br>`ejona@google.com`<br>created 2015-03-17 |
| `com.google.protobuf:protoc:3.25.8` | direct | PGP signed | 5 signed / 0 checksum | `1A55F091AD28C07F831FA44D7905DE25C78AD456`<br>created 2023-07-10<br><br>`1DBB44E80F61493D6369B5FB95C15058A5EDA4F1`<br>Eric Anderson (Maven Central)<br>`ejona@google.com`<br>created 2015-03-17 |
| `com.google.zxing:core:3.5.4` | direct | PGP signed | 2 signed / 0 checksum | `CE3285F320685193D11FEA01F6CE9695C9318406`<br>Sean Owen (ZXing)<br>`srowen@gmail.com`<br>created 2013-07-05 |
| `com.googlecode.jcsv:jcsv:1.4.0` | direct | PGP signed | 2 signed / 0 checksum | `93F864CEC9C19C6ABA6E0134107C8E67A79F79DA`<br>Eike Bergmann<br>`skironnet@gmail.com`<br>created 2012-02-12 |
| `com.natpryce:make-it-easy:4.0.1` | direct | PGP signed | 2 signed / 0 checksum | `207EEB28C8E18344209ACFBA08D10FD8BAD264C9`<br>Nat Pryce<br>`sw@natpryce.com`<br>created 2012-10-23 |
| `com.sparkjava:spark-core:2.9.4` | direct | PGP signed | 2 signed / 0 checksum | `284C69F182F53A95F3D57966CF152F806378D293`<br>Per Wendel<br>`per.i.wendel@gmail.com`<br>created 2022-07-10 |
| `com.squareup.moshi:moshi:1.15.2` | transitive | PGP signed | 2 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.squareup.okhttp3:logging-interceptor:4.12.0` | transitive | PGP signed | 2 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.squareup.okhttp3:okhttp-bom:4.12.0` | transitive | PGP signed | 1 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.squareup.okhttp3:okhttp:4.12.0` | transitive | PGP signed | 2 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.squareup.okio:okio-jvm:3.7.0` | transitive | PGP signed | 2 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.squareup.okio:okio:3.7.0` | transitive | PGP signed | 1 signed / 0 checksum | `DBD744ACE7ADE6AA50DD591F66B50994442D2D40`<br>Square Clippy<br>`opensource@squareup.com`<br>created 2021-07-09 |
| `com.sun.istack:istack-commons-runtime:4.1.2` | transitive | PGP signed | 2 signed / 0 checksum | `04543577D6A9CC626239C50C7ECBD740FF06AEB5`<br>Eclipse Implementation of JAXB Project<br>`jaxb-impl-dev@eclipse.org`<br>created 2018-09-11 |
| `com.typesafe:config:1.4.8` | direct | PGP signed | 2 signed / 0 checksum | `DFD60A08EC2B0CECED24A01F36A22209606109DC`<br>Secure Bot<br>`lightbend-tools-secure@lightbend.com`<br>created 2025-07-10 |
| `commons-codec:commons-codec:1.19.0` | transitive | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12<br><br>`F4DD59C90148BDC52BEB90A4530AA5F25C25011F`<br>created 2025-10-27 |
| `commons-codec:commons-codec:1.22.0` | direct | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12<br><br>`F4DD59C90148BDC52BEB90A4530AA5F25C25011F`<br>created 2025-10-27 |
| `commons-io:commons-io:2.22.0` | direct | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12<br><br>`F4DD59C90148BDC52BEB90A4530AA5F25C25011F`<br>created 2025-10-27 |
| `commons-logging:commons-logging:1.2` | transitive | PGP signed | 2 signed / 0 checksum | `0CC641C3A62453AB390066C4A41F13C999945293`<br>created 2012-01-19 |
| `eu.neilalexander:jnacl:1.0.0` | transitive | PGP signed | 2 signed / 0 checksum | `2F8B75551BAF4A693C1A7F9A8C7B8F00E43F742E`<br>Roy Lenferink (CODE SIGNING KEY)<br>`rlenferink@apache.org`<br>created 2018-01-12 |
| `io.github.classgraph:classgraph:4.8.184` | transitive | PGP signed | 2 signed / 0 checksum | `1F47744C9B6E14F2049C2857F1F111AF65925306`<br>created 2015-01-14 |
| `io.github.java-diff-utils:java-diff-utils:4.12` | transitive | PGP signed | 2 signed / 0 checksum | `D477D51812E692011DB11E66A6EA2E2BF22E0543`<br>created 2013-10-05 |
| `io.grpc:grpc-api:1.81.0` | transitive | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-context:1.81.0` | transitive | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-core:1.81.0` | direct | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-netty-shaded:1.81.0` | direct | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-protobuf-lite:1.81.0` | transitive | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-protobuf:1.81.0` | direct | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-stub:1.81.0` | direct | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:grpc-util:1.81.0` | transitive | PGP signed | 2 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.grpc:protoc-gen-grpc-java:1.81.0` | direct | PGP signed | 5 signed / 0 checksum | `B02335AA54CCF21E52BBF9ABD9C565AA72BA2FDD`<br>created 2018-04-27 |
| `io.perfmark:perfmark-api:0.27.0` | transitive | PGP signed | 2 signed / 0 checksum | `C6F7D1C804C821F49AF3BFC13AD93C3C677A106E`<br>Carl Mastrangelo<br>`carl@carlmastrangelo.com`<br>created 2019-05-31 |
| `io.swagger.core.v3:swagger-annotations-jakarta:2.2.49` | transitive | PGP signed | 2 signed / 0 checksum | `3E61D8C230332482009D7F0EDB901B24CAD38BC4`<br>swaggerapi<br>`devops@smartbear.com`<br>created 2020-07-21 |
| `io.swagger.core.v3:swagger-core-jakarta:2.2.49` | transitive | PGP signed | 2 signed / 0 checksum | `3E61D8C230332482009D7F0EDB901B24CAD38BC4`<br>swaggerapi<br>`devops@smartbear.com`<br>created 2020-07-21 |
| `io.swagger.core.v3:swagger-integration-jakarta:2.2.49` | transitive | PGP signed | 2 signed / 0 checksum | `3E61D8C230332482009D7F0EDB901B24CAD38BC4`<br>swaggerapi<br>`devops@smartbear.com`<br>created 2020-07-21 |
| `io.swagger.core.v3:swagger-jaxrs2-jakarta:2.2.49` | direct | PGP signed | 2 signed / 0 checksum | `3E61D8C230332482009D7F0EDB901B24CAD38BC4`<br>swaggerapi<br>`devops@smartbear.com`<br>created 2020-07-21 |
| `io.swagger.core.v3:swagger-models-jakarta:2.2.49` | transitive | PGP signed | 2 signed / 0 checksum | `3E61D8C230332482009D7F0EDB901B24CAD38BC4`<br>swaggerapi<br>`devops@smartbear.com`<br>created 2020-07-21 |
| `jakarta.activation:jakarta.activation-api:2.1.4` | transitive | PGP signed | 2 signed / 0 checksum | `6DD3B8C64EF75253BEB2C53AD908A43FB7EC07AC`<br>Eclipse Project for JAF<br>`jaf-dev@eclipse.org`<br>created 2018-10-03 |
| `jakarta.annotation:jakarta.annotation-api:3.0.0` | transitive | PGP signed | 2 signed / 0 checksum | `59A8E169739301FD48139CA00E325BECB6962A24`<br>Eclipse Project for Common Annotations<br>`ca-dev@eclipse.org`<br>created 2018-10-03 |
| `jakarta.inject:jakarta.inject-api:2.0.1` | transitive | PGP signed | 2 signed / 0 checksum | `4021EEEAFF5DE8404DCD0A270AA3E5C3D232E79B`<br>Jakarta Contexts and Dependency Injection<br>`cdi-dev@eclipse.org`<br>created 2019-07-24 |
| `jakarta.validation:jakarta.validation-api:3.1.0` | transitive | PGP signed | 2 signed / 0 checksum | `21D09437979F5953FFEEA59C2753A900612D3FF1`<br>Jakarta Validation Project<br>`validation-dev@eclipse.org`<br>created 2023-10-02 |
| `jakarta.ws.rs:jakarta.ws.rs-api:4.0.0` | transitive | PGP signed | 2 signed / 0 checksum | `FFD433E89FCB22C79A8DD011B4BF94F677CAA76F`<br>created 2018-08-10 |
| `jakarta.xml.bind:jakarta.xml.bind-api:4.0.5` | transitive | PGP signed | 2 signed / 0 checksum | `FC411CD3CB7DCB0ABC9801058118B3BCDB1A5000`<br>created 2018-10-03 |
| `javax.annotation:javax.annotation-api:1.3.2` | direct | PGP signed | 2 signed / 0 checksum | `4F7E32D440EF90A83011A8FC6425559C47CC79C4`<br>created 2011-05-21 |
| `javax.inject:javax.inject:1` | transitive | checksum fallback | 0 signed / 2 checksum | - |
| `javax.servlet:javax.servlet-api:3.1.0` | transitive | PGP signed | 2 signed / 0 checksum | `4F7E32D440EF90A83011A8FC6425559C47CC79C4`<br>created 2011-05-21 |
| `kr.motd.maven:os-maven-plugin:1.7.1` | transitive | PGP signed | 2 signed / 0 checksum | `8858D45BE9B276802318155B96FB9DB219F3338D`<br>Trustin Heuiseung Lee<br>`t@motd.kr`<br>created 2010-06-14 |
| `net.bytebuddy:byte-buddy-agent:1.17.7` | transitive | PGP signed | 2 signed / 0 checksum | `A7892505CF1A58076453E52D7999BEFBA1039E8B`<br>Rafael Winterhalter<br>`rafael.wth@gmail.com`<br>created 2019-11-08 |
| `net.bytebuddy:byte-buddy:1.17.7` | transitive | PGP signed | 2 signed / 0 checksum | `A7892505CF1A58076453E52D7999BEFBA1039E8B`<br>Rafael Winterhalter<br>`rafael.wth@gmail.com`<br>created 2019-11-08 |
| `net.bytebuddy:byte-buddy:1.18.3` | transitive | PGP signed | 2 signed / 0 checksum | `A7892505CF1A58076453E52D7999BEFBA1039E8B`<br>Rafael Winterhalter<br>`rafael.wth@gmail.com`<br>created 2019-11-08 |
| `net.i2p:i2p:2.14.1` | direct | PGP signed | 2 signed / 0 checksum | `70D2060738BEF80523ACAFF7D75C03B39B5E14E1`<br>eyedeekay (alias for idki2p@mail.i2p)<br>`idki2p@i2pmail.org`<br>created 2017-07-11 |
| `net.jcip:jcip-annotations:1.0` | transitive | checksum fallback | 0 signed / 2 checksum | - |
| `net.sf.jopt-simple:jopt-simple:5.0.4` | direct | PGP signed | 2 signed / 0 checksum | `517B94F8D0A46317A28D8AB30DA8A5EC02D11EAD`<br>Paul Holser<br>`pholser@alumni.rice.edu`<br>created 2011-05-12 |
| `org.apache.commons:commons-compress:1.28.0` | direct | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12 |
| `org.apache.commons:commons-lang3:3.18.0` | transitive | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12 |
| `org.apache.commons:commons-lang3:3.20.0` | direct | PGP signed | 2 signed / 0 checksum | `2DB4F1EF0FA761ECC4EA935C86FDC7E2A11262CB`<br>Gary David Gregory (Code signing key)<br>`ggregory@apache.org`<br>created 2011-04-12 |
| `org.apache.httpcomponents:httpclient:4.5.14` | direct | PGP signed | 2 signed / 0 checksum | `0785B3EFF60B1B1BEA94E0BB7C25280EAE63EBE5`<br>Oleg Kalnichevski<br>`oleg@ural.ru`<br>created 2006-02-07 |
| `org.apache.httpcomponents:httpcore:4.4.16` | transitive | PGP signed | 2 signed / 0 checksum | `0785B3EFF60B1B1BEA94E0BB7C25280EAE63EBE5`<br>Oleg Kalnichevski<br>`oleg@ural.ru`<br>created 2006-02-07 |
| `org.apiguardian:apiguardian-api:1.1.2` | transitive | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.assertj:assertj-core:3.27.7` | direct | PGP signed | 2 signed / 0 checksum | `BE685132AFD2740D9095F9040CC0B712FEE75827`<br>AssertJ<br>`assertj@assertj.github.io`<br>created 2020-10-12 |
| `org.bitbucket.cowwoc:diff-match-patch:1.2` | direct | PGP signed | 2 signed / 0 checksum | `64CD4D429F3BCD7F48BEE410E5CDB6E74294955A`<br>created 2010-11-07 |
| `org.bouncycastle:bcpg-jdk18on:1.84` | direct | PGP signed | 2 signed / 0 checksum | `7B121B76A7ED6CE6E60AD51784E913A8E3A748C0`<br>The Legion of the Bouncy Castle Inc. (Maven Repository Artifact Signer)<br>`bcmavensync@bouncycastle.org`<br>created 2023-06-07 |
| `org.bouncycastle:bcprov-jdk18on:1.84` | direct | PGP signed | 2 signed / 0 checksum | `7B121B76A7ED6CE6E60AD51784E913A8E3A748C0`<br>The Legion of the Bouncy Castle Inc. (Maven Repository Artifact Signer)<br>`bcmavensync@bouncycastle.org`<br>created 2023-06-07 |
| `org.bouncycastle:bcutil-jdk18on:1.84` | transitive | PGP signed | 2 signed / 0 checksum | `7B121B76A7ED6CE6E60AD51784E913A8E3A748C0`<br>The Legion of the Bouncy Castle Inc. (Maven Repository Artifact Signer)<br>`bcmavensync@bouncycastle.org`<br>created 2023-06-07 |
| `org.checkerframework:checker-qual:4.1.0` | direct | PGP signed | 2 signed / 0 checksum | `19BEAB2D799C020F17C69126B16698A4ADF4D638`<br>created 2014-03-28 |
| `org.eclipse.angus:angus-activation:2.0.3` | transitive | PGP signed | 2 signed / 0 checksum | `BCA1F17506AF088F3A964A9C0459A2B383ED8C11`<br>created 2021-07-30 |
| `org.eclipse.jetty.websocket:websocket-api:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty.websocket:websocket-client:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty.websocket:websocket-common:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty.websocket:websocket-server:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty.websocket:websocket-servlet:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-client:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-http:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-io:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-security:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-server:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-servlet:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-util-ajax:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-util:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-webapp:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.eclipse.jetty:jetty-xml:9.4.48.v20220622` | transitive | PGP signed | 2 signed / 0 checksum | `B59B67FD7904984367F931800818D9D68FB67BAC`<br>Joakim Erdfelt<br>`joakime@apache.org`<br>created 2006-12-10 |
| `org.fxmisc.easybind:easybind:1.0.3` | direct | PGP signed | 2 signed / 0 checksum | `5E13B520F0BCBB359C6ED54A4A23006A8E767508`<br>Tomas Mikula<br>`tomas.mikula@gmail.com`<br>created 2014-03-05 |
| `org.glassfish.hk2.external:aopalliance-repackaged:4.0.0-M3` | transitive | PGP signed | 2 signed / 0 checksum | `D4A77129F00F736293BE5A51AFC18A2271EDDFE1`<br>Eclipse GlassFish<br>`glassfish-dev@eclipse.org`<br>created 2018-10-02 |
| `org.glassfish.hk2:hk2-api:4.0.0-M3` | transitive | PGP signed | 2 signed / 0 checksum | `D4A77129F00F736293BE5A51AFC18A2271EDDFE1`<br>Eclipse GlassFish<br>`glassfish-dev@eclipse.org`<br>created 2018-10-02 |
| `org.glassfish.hk2:hk2-locator:4.0.0-M3` | transitive | PGP signed | 2 signed / 0 checksum | `D4A77129F00F736293BE5A51AFC18A2271EDDFE1`<br>Eclipse GlassFish<br>`glassfish-dev@eclipse.org`<br>created 2018-10-02 |
| `org.glassfish.hk2:hk2-utils:4.0.0-M3` | transitive | PGP signed | 2 signed / 0 checksum | `D4A77129F00F736293BE5A51AFC18A2271EDDFE1`<br>Eclipse GlassFish<br>`glassfish-dev@eclipse.org`<br>created 2018-10-02 |
| `org.glassfish.hk2:osgi-resource-locator:3.0.0` | transitive | PGP signed | 2 signed / 0 checksum | `D4A77129F00F736293BE5A51AFC18A2271EDDFE1`<br>Eclipse GlassFish<br>`glassfish-dev@eclipse.org`<br>created 2018-10-02 |
| `org.glassfish.jaxb:jaxb-core:4.0.8` | transitive | PGP signed | 2 signed / 0 checksum | `04543577D6A9CC626239C50C7ECBD740FF06AEB5`<br>Eclipse Implementation of JAXB Project<br>`jaxb-impl-dev@eclipse.org`<br>created 2018-09-11 |
| `org.glassfish.jaxb:jaxb-runtime:4.0.8` | direct | PGP signed | 2 signed / 0 checksum | `04543577D6A9CC626239C50C7ECBD740FF06AEB5`<br>Eclipse Implementation of JAXB Project<br>`jaxb-impl-dev@eclipse.org`<br>created 2018-09-11 |
| `org.glassfish.jaxb:txw2:4.0.8` | transitive | PGP signed | 2 signed / 0 checksum | `04543577D6A9CC626239C50C7ECBD740FF06AEB5`<br>Eclipse Implementation of JAXB Project<br>`jaxb-impl-dev@eclipse.org`<br>created 2018-09-11 |
| `org.glassfish.jersey.containers:jersey-container-jdk-http:4.0.2` | direct | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.core:jersey-client:4.0.2` | transitive | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.core:jersey-common:4.0.2` | transitive | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.core:jersey-server:4.0.2` | transitive | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.ext:jersey-entity-filtering:4.0.2` | transitive | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.inject:jersey-hk2:4.0.2` | direct | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.glassfish.jersey.media:jersey-media-json-jackson:4.0.2` | direct | PGP signed | 2 signed / 0 checksum | `0B743A794876D3C78AB542A118D239B1CBCD2236`<br>created 2018-10-03 |
| `org.gradle.kotlin.kotlin-dsl:org.gradle.kotlin.kotlin-dsl.gradle.plugin:6.2.0` | direct | checksum fallback | 0 signed / 1 checksum | - |
| `org.gradle.kotlin:gradle-kotlin-dsl-plugins:6.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `1BD97A6A154E7810EE0BC832E2F38302C8075E3D`<br>Gradle Inc.<br>`maven-publishing@gradle.com`<br>created 2022-12-29 |
| `org.gradlex:reproducible-builds:1.1` | direct | PGP signed | 2 signed / 0 checksum | `66D7CBFF956830FE9F5A723AFE6C7D77A1CE15A6`<br>GradleX Code Signing<br>`team@gradlex.org`<br>created 2022-08-13 |
| `org.hamcrest:hamcrest:3.0` | direct | PGP signed | 2 signed / 0 checksum | `4DB1A49729B053CAF015CEE9A6ADFC93EF34893E`<br>created 2012-05-14<br><br>`E3A9F95079E84CE201F7CF60BEDE11EAF1164480`<br>Joe Schmetzer<br>`joe@exubero.com`<br>created 2018-11-21 |
| `org.javassist:javassist:3.30.2-GA` | transitive | PGP signed | 2 signed / 0 checksum | `E5C3B1929191DF06136CCB2B164779204E106A76`<br>Shigeru Chiba (Javassist Developer)<br>`chiba@javassist.org`<br>created 2021-05-07 |
| `org.jetbrains.kotlin:abi-tools-api:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:abi-tools:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:fus-statistics-gradle-plugin:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-assignment-compiler-plugin-embeddable:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-assignment:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-build-statistics:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-build-tools-api:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-build-tools-impl:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-compiler-embeddable:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-compiler-runner:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-daemon-client:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-daemon-embeddable:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin-annotations:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin-api:2.2.0` | transitive | PGP signed | 3 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin-idea-proto:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin-idea:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin-model:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-gradle-plugins-bom:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-klib-commonizer-api:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-klib-commonizer-embeddable:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-metadata-jvm:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-native-utils:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-reflect:1.6.10` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-reflect:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-sam-with-receiver-compiler-plugin-embeddable:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-sam-with-receiver:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-script-runtime:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-scripting-common:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-scripting-compiler-embeddable:2.2.0` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-scripting-compiler-impl-embeddable:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-scripting-jvm:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.3.21` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.3.21` | direct | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-stdlib:1.9.21` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-stdlib:2.2.0` | direct | PGP signed | 3 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-stdlib:2.3.21` | transitive | PGP signed | 3 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-tooling-core:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-util-io:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-util-klib-metadata:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlin:kotlin-util-klib:2.2.0` | transitive | PGP signed | 2 signed / 0 checksum | `6F538074CCEBF35F28AF9B066A0975F8B1127B83`<br>Kotlin Release<br>`kt-a@jetbrains.com`<br>created 2019-06-01 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.0` | transitive | PGP signed | 2 signed / 0 checksum | `E7DC75FC24FB3C8DFE8086AD3D5839A2262CBBFB`<br>Kotlin Libraries Release<br>`kt-libraries@jetbrains.com`<br>created 2020-12-09 |
| `org.jetbrains:annotations:13.0` | direct | PGP signed | 2 signed / 0 checksum | `2E3A1AFFE42B5F53AF19F780BCF4173966770193`<br>IntelliJ IDEA Sign Key<br>`intellij-idea-sign-key-noreply@jetbrains.com`<br>created 2013-12-10 |
| `org.jetbrains:annotations:26.1.0` | direct | PGP signed | 2 signed / 0 checksum | `33FD4BFD33554634053D73C0C2148900BCD3C2AF`<br>Download<br>`download@jetbrains.com`<br>created 2021-03-15 |
| `org.jspecify:jspecify:1.0.0` | transitive | PGP signed | 2 signed / 0 checksum | `41CD49B4EF5876F9E9F691DABAC30622339994C4`<br>Chris Povirk<br>`cpovirk@google.com`<br>created 2017-06-22 |
| `org.junit.jupiter:junit-jupiter-api:6.0.3` | direct | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.jupiter:junit-jupiter-engine:6.0.3` | direct | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.jupiter:junit-jupiter-params:6.0.3` | direct | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.jupiter:junit-jupiter:6.0.3` | direct | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.platform:junit-platform-commons:6.0.3` | transitive | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.platform:junit-platform-engine:6.0.3` | transitive | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit.platform:junit-platform-launcher:6.0.3` | direct | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.junit:junit-bom:6.0.3` | transitive | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.mockito:mockito-core:5.23.0` | direct | PGP signed | 2 signed / 0 checksum | `147B691A19097624902F4EA9689CBE64F4BC997F`<br>Szczepan Faber<br>`szczepiq@gmail.com`<br>created 2021-02-14 |
| `org.mockito:mockito-junit-jupiter:5.23.0` | direct | PGP signed | 2 signed / 0 checksum | `147B691A19097624902F4EA9689CBE64F4BC997F`<br>Szczepan Faber<br>`szczepiq@gmail.com`<br>created 2021-02-14 |
| `org.objenesis:objenesis:3.3` | transitive | PGP signed | 2 signed / 0 checksum | `E85AED155021AF8A6C6B7A4A7C7D8456294423BA`<br>created 2010-05-13 |
| `org.openjfx:javafx-base:21.0.13` | direct | PGP signed | 7 signed / 0 checksum | `81CCDC71C7D61C179B27002D6A9FBE152D4C64D1`<br>created 2013-08-12 |
| `org.openjfx:javafx-controls:21.0.13` | direct | PGP signed | 7 signed / 0 checksum | `81CCDC71C7D61C179B27002D6A9FBE152D4C64D1`<br>created 2013-08-12 |
| `org.openjfx:javafx-fxml:21.0.13` | direct | PGP signed | 7 signed / 0 checksum | `81CCDC71C7D61C179B27002D6A9FBE152D4C64D1`<br>created 2013-08-12 |
| `org.openjfx:javafx-graphics:21.0.13` | direct | PGP signed | 7 signed / 0 checksum | `81CCDC71C7D61C179B27002D6A9FBE152D4C64D1`<br>created 2013-08-12 |
| `org.openjfx:javafx-plugin:0.1.0` | direct | checksum fallback | 0 signed / 2 checksum | - |
| `org.opentest4j:opentest4j:1.3.0` | transitive | PGP signed | 2 signed / 0 checksum | `FF6E2C001948C5F2F38B0CC385911F425EC61B51`<br>Marc Philipp<br>`marc@junit.org`<br>created 2018-04-08 |
| `org.pcollections:pcollections:2.1.2` | transitive | PGP signed | 2 signed / 0 checksum | `908366594E746BF3C449F5622BE5D98F751F4136`<br>Harold Cooper<br>`harold@mit.edu`<br>created 2010-06-07 |
| `org.projectlombok:lombok:1.18.46` | direct | PGP signed | 2 signed / 0 checksum | `D421D1DF4570BFB13E485D0BF95ADD0A28D2F139`<br>created 2011-03-08 |
| `org.slf4j:slf4j-api:2.0.17` | direct | PGP signed | 2 signed / 0 checksum | `60200AC4AE761F1614D6C46766D68DAA073BE985`<br>Ceki Gulcu<br>`ceki@qos.ch`<br>created 2022-08-08 |
| `org.slf4j:slf4j-api:2.0.18` | direct | PGP signed | 2 signed / 0 checksum | `60200AC4AE761F1614D6C46766D68DAA073BE985`<br>Ceki Gulcu<br>`ceki@qos.ch`<br>created 2022-08-08 |
| `org.tukaani:xz:1.12` | direct | PGP signed | 2 signed / 0 checksum | `3690C240CE51B4670D30AD1C38EE757D69184620`<br>Lasse Collin<br>`lasse.collin@tukaani.org`<br>created 2010-10-24 |
| `org.yaml:snakeyaml:2.6` | transitive | PGP signed | 2 signed / 0 checksum | `2FC53E6B1F681184F4CCD637F5C81DE10A0B8ECC`<br>Andrey Somov (SnakeYAML)<br>`public.somov@gmail.com`<br>created 2024-05-11 |
| `org.zeromq:jeromq:0.6.0` | transitive | PGP signed | 2 signed / 0 checksum | `22394BC36212ED3694AEF8DCFB2EA0369C925EE1`<br>created 2023-09-16 |
