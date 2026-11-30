package cn.mcmod.wiki.exporter.task;

import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.UserPrincipal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WindowsDiagnosticProbe {
    private static final Set<AclEntryPermission> CONTENT_PERMISSIONS = EnumSet.of(
        AclEntryPermission.READ_DATA, AclEntryPermission.WRITE_DATA, AclEntryPermission.APPEND_DATA);

    public static void main(String[] args) throws IOException {
        Path temp = Path.of(args[0]);
        Path result = Path.of(args[1]);
        String inheritedGroup = args[2];
        String currentAccount = args[3];
        String administratorGroup = args[4];
        var facts = new LinkedHashMap<String, Object>();
        facts.put("os", System.getProperty("os.name"));
        facts.put("osVersion", System.getProperty("os.version"));
        facts.put("jdk", Runtime.version().toString());
        facts.put("jdkVendor", System.getProperty("java.vendor"));
        facts.put("observedUtc", Instant.now().toString());
        try {
            require(System.getProperty("os.name").startsWith("Windows"), "Windows runtime required");
            require(Runtime.version().feature() == 17, "JDK 17 runtime required");
            Path owned = Files.createTempDirectory(temp, "mcmods-diagnostics-owned-");
            Path staging = Files.createDirectory(owned.resolve("staging"));
            Path logs = Files.createDirectory(owned.resolve("logs"));
            facts.put("filesystem", Files.getFileStore(logs).type());
            require("NTFS".equalsIgnoreCase((String) facts.get("filesystem")), "Real NTFS required");
            AclFileAttributeView parentAcl = acl(logs);
            UserPrincipal owner = parentAcl.getOwner();
            var identities = logs.getFileSystem().getUserPrincipalLookupService();
            UserPrincipal processUser = identities.lookupPrincipalByName(currentAccount);
            UserPrincipal administrators = identities.lookupPrincipalByGroupName(administratorGroup);
            UserPrincipal testReader = identities.lookupPrincipalByGroupName(inheritedGroup);
            facts.put("directoryOwnerMatchesCurrentAccount", owner.equals(processUser));
            facts.put("directoryOwnerIsBuiltinAdministrators", owner.equals(administrators));
            facts.put("javaAccountLookupMatchesCurrentAccount", processUser.equals(
                identities.lookupPrincipalByName(System.getProperty("user.name"))));
            require(!owner.equals(testReader) && !processUser.equals(testReader), "The control reader must be a separate principal");
            parentAcl.setAcl(List.of(
                allow(owner, EnumSet.allOf(AclEntryPermission.class), AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT),
                allow(testReader, EnumSet.of(AclEntryPermission.READ_DATA, AclEntryPermission.READ_ATTRIBUTES), AclEntryFlag.FILE_INHERIT)
            ));
            Path control = Files.writeString(logs.resolve("ordinary-control.txt"), "synthetic control");
            facts.put("ordinaryFileHasInheritedReader", acl(control).getAcl().stream().anyMatch(entry ->
                entry.type() == AclEntryType.ALLOW && entry.principal().equals(testReader)
                    && entry.permissions().contains(AclEntryPermission.READ_DATA)));

            var failure = new IOException("synthetic diagnostic cause", new IOException("synthetic inner cause"));
            failure.addSuppressed(new IOException("synthetic suppressed detail"));
            var diagnostic = new LocalExportDiagnostics(logs, staging, "synthetic.zip");
            diagnostic.sample("resources", "synthetic object", failure, false);
            diagnostic.close(3);
            List<Path> paths = diagnosticFiles(logs);
            facts.put("diagnosticFileCount", paths.size());
            if (paths.size() == 1) {
                Path file = paths.get(0);
                AclFileAttributeView view = acl(file);
                List<AclEntry> entries = view.getAcl();
                facts.put("diagnosticOwnerMatchesDirectoryOwner", owner.equals(view.getOwner()));
                facts.put("diagnosticOwnerMatchesCurrentAccount", processUser.equals(view.getOwner()));
                facts.put("diagnosticOwnerIsBuiltinAdministrators", administrators.equals(view.getOwner()));
                facts.put("diagnosticAclEntries", entries.size());
                facts.put("currentAccountHasContentReadAndWrite", entries.stream().anyMatch(entry ->
                    entry.type() == AclEntryType.ALLOW && entry.principal().equals(processUser)
                        && entry.permissions().containsAll(CONTENT_PERMISSIONS)));
                facts.put("otherPrincipalContentGrantCount", entries.stream().filter(entry ->
                    entry.type() == AclEntryType.ALLOW && !entry.principal().equals(processUser)
                        && entry.permissions().stream().anyMatch(CONTENT_PERMISSIONS::contains)).count());
                facts.put("controlReaderAlsoGrantedDiagnosticRead", entries.stream().anyMatch(entry ->
                    entry.type() == AclEntryType.ALLOW && entry.principal().equals(testReader)
                        && entry.permissions().contains(AclEntryPermission.READ_DATA)));
                String text = Files.readString(file);
                facts.put("boundedTraceAndFooterPresent", text.contains("\"job\":\"synthetic.zip\"")
                    && text.contains("\"stage\":\"resources\"") && text.contains("synthetic object")
                    && text.contains("Caused by: java.io.IOException: synthetic inner cause")
                    && text.contains("Suppressed: java.io.IOException: synthetic suppressed detail")
                    && text.contains("without a stack sample: 2"));
            }

            Path cleanLogs = owned.resolve("clean-logs");
            new LocalExportDiagnostics(cleanLogs, staging, "clean.zip").close(0);
            facts.put("zeroErrorsCreateNoLog", Files.notExists(cleanLogs));
            Path blocked = Files.writeString(owned.resolve("blocked"), "synthetic fixture");
            var unavailable = new LocalExportDiagnostics(blocked, staging, "blocked.zip");
            unavailable.sample("resources", "synthetic initial failure", failure, false);
            unavailable.close(1);
            facts.put("blockedPathLeftIntact", Files.readString(blocked).equals("synthetic fixture"));
            Files.delete(blocked);
            unavailable.sample("resources", "synthetic second failure", failure, false);
            unavailable.close(2);
            facts.put("sameJobDoesNotReopenAfterLoggingFailure", Files.notExists(blocked));
            var nextJob = new LocalExportDiagnostics(blocked, staging, "later.zip");
            nextJob.sample("resources", "synthetic new job", failure, false);
            nextJob.close(1);
            facts.put("newJobStillWritesDiagnostic", Files.isDirectory(blocked) && diagnosticFiles(blocked).size() == 1);

            require(Boolean.TRUE.equals(facts.get("ordinaryFileHasInheritedReader")), "Synthetic NTFS inherited control missing");
            require(Integer.valueOf(1).equals(facts.get("diagnosticFileCount")), "Expected exactly one diagnostic file");
            require(Boolean.TRUE.equals(facts.get("javaAccountLookupMatchesCurrentAccount")), "Java principal lookup differs from the Windows process token");
            require(Boolean.TRUE.equals(facts.get("currentAccountHasContentReadAndWrite")), "Missing data access for the current process account");
            require(Long.valueOf(0).equals(facts.get("otherPrincipalContentGrantCount")), "Diagnostic ACL grants another principal content access");
            for (String key : List.of("boundedTraceAndFooterPresent", "zeroErrorsCreateNoLog", "blockedPathLeftIntact",
                "sameJobDoesNotReopenAfterLoggingFailure", "newJobStillWritesDiagnostic")) {
                require(Boolean.TRUE.equals(facts.get(key)), key);
            }
            facts.put("result", "PASS");
        } catch (IOException | RuntimeException | AssertionError failure) {
            facts.put("result", "FAIL");
            facts.put("failureClass", failure.getClass().getSimpleName());
            throw failure;
        } finally {
            Files.writeString(result, new GsonBuilder().setPrettyPrinting().create().toJson(facts) + System.lineSeparator());
        }
    }

    private static AclEntry allow(UserPrincipal principal, Set<AclEntryPermission> permissions, AclEntryFlag... flags) {
        return AclEntry.newBuilder().setPrincipal(principal).setType(AclEntryType.ALLOW)
            .setPermissions(permissions).setFlags(flags).build();
    }

    private static AclFileAttributeView acl(Path path) {
        AclFileAttributeView view = Files.getFileAttributeView(path, AclFileAttributeView.class);
        require(view != null, "Windows ACL view required");
        return view;
    }

    private static List<Path> diagnosticFiles(Path path) throws IOException {
        try (var files = Files.list(path)) {
            return files.filter(file -> file.getFileName().toString().startsWith("mcmods-export-"))
                .toList();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
