# Publishing issue-triage-agent

## GitHub release (no account needed beyond this repo)
Create a GitHub release from a tag such as `v1.0.1` (the repo has no CI release workflow yet).

## Maven Central (needs a Sonatype Central account, not created yet)
1. Sign in at https://central.sonatype.com with the GitHub account and register the namespace `io.github.deepak-ai369` (verified through GitHub, no domain needed). The current groupId `dev.deepak` would need a domain you own, so change `groupId` in `pom.xml` before the first publish.
2. Generate a GPG key and publish its public key to a keyserver. Generate a Central user token.
3. Add `maven-source-plugin`, `maven-javadoc-plugin`, `maven-gpg-plugin` and `central-publishing-maven-plugin` to the pom (Central rejects a release without sources, javadoc and signatures). The pom already has name, description, URL, license, developer and SCM entries.
4. Store the token and GPG key as repository secrets, then run `mvn -B deploy` from a tagged commit.
Central releases cannot be deleted or overwritten, so check the version first.
