# ReviewPilot release candidate

## Offline demo

Use Java 21 with dependencies already cached. Start in a fresh shell with no service credentials or external database settings. The dev profile uses in-memory H2.

```sh
REVIEWPILOT_LOCAL_DEMO=true LLM_ENABLED=false REVIEWPILOT_WRITEBACK_ENABLED=false mvn -o spring-boot:run -Dspring-boot.run.profiles=dev
```

Open <http://127.0.0.1:8080/> on the same machine. Paste the complete sample below. Leave **Also send** unchecked and select **Submit diff**.

```diff
diff --git a/src/main/java/example/Report.java b/src/main/java/example/Report.java
--- a/src/main/java/example/Report.java
+++ b/src/main/java/example/Report.java
@@ -1 +1,2 @@
-class Report {}
+// TODO validate input
+class Report {}
```

Look for a completed review with a TODO finding at added line 1 and no model call or posted comment. Submit the same text again to verify the same review ID. Stop with Ctrl+C to discard the in-memory database.

## Architecture and changes

The [architecture diagram](../README.md#architecture) follows a review from intake to reporting. Signed webhook deliveries have their own durable queue. Workers recheck access before processing. Model work requires available capacity and a persistent budget reservation. Local jobs additionally carry an explicit consent flag. A busy slot delays processing. A failed model stage preserves the rules report and requires an explicit retry.

Clients should handle PARTIAL and HTTP 429, use list results for navigation and fetch individual reviews for findings. Write-back defaults to preview. Before a live comment, the worker checks the current PR revision and state. An uncertain send requires reconciliation. Remote changes can still race with posting.

## Upgrade and rollback

1. Stop old workers and back up MySQL. Test a restore in isolation. Keep model and comment switches off during validation.
2. Start one upgraded instance. Flyway applies migrations through V12. Verify health, an archived identity and a synthetic review before admitting traffic. Existing local jobs have no model consent.
3. Review storage limits and the archive policy before enabling intake. Archiving removes report content permanently while preserving identity and accounting.
4. To roll back, stop the candidate and restore the matching pre-upgrade database and application together. Account separately for writes since the backup.

Before deployment, verify the target architecture, image vulnerability reports, TLS, access controls and restore procedure. The [historical benchmark](evaluation.md) sampled model-only and hybrid runs independently. It cannot establish a paired improvement or a new score for this candidate.

## Container verification

The database build verifies the Oracle packages and removes the optional Shell from the preparation stage. The entrypoint starts directly as mysql, so it does not use gosu. A fresh final stage receives one filesystem layer and the RPM database. Initialization scripts that depend on mysqlsh or root ownership changes are unsupported. Check restored data directory permissions before starting the service.

After building Compose images, check the exact local images on each target architecture with Docker Scout. A nonzero exit or incomplete scan blocks release.

```sh
docker compose build
docker scout cves --only-severity critical,high --exit-code local://reviewpilot-mysql-minimal:ol9-20261231
```

For the application, use the same scan command with the app image tag printed by Compose. Refresh the pinned image digests and repeat migration, HTTP and restart checks when rebuilding for a new release.
