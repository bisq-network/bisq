package bisq.common.config;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.UncheckedIOException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static bisq.common.config.Config.*;
import static java.lang.String.format;
import static java.lang.System.getProperty;
import static java.nio.file.Files.createTempFile;
import static org.hamcrest.CoreMatchers.equalTo;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class ConfigTests {

    // Note: "DataDirProperties" in the test method names below represent the group of
    // configuration options that influence the location of a Bisq node's data directory.
    // These options include appName, userDataDir, appDataDir and configFile

    @Test
    public void whenNoArgCtorIsCalled_thenDefaultAppNameIsSetToTempValue() {
        Config config = new Config();
        String defaultAppName = config.defaultAppName;
        String regex = "Bisq\\d{2,}Temp";
        assertTrue(defaultAppName.matches(regex),
                format("Temp app name '%s' failed to match '%s'", defaultAppName, regex));
    }

    @Test
    public void whenAppNameOptionIsSet_thenAppNamePropertyDiffersFromDefaultAppNameProperty() {
        Config config = configWithOpts(opt(APP_NAME, "My-Bisq"));
        assertThat(config.appName, equalTo("My-Bisq"));
        assertThat(config.appName, not(equalTo(config.defaultAppName)));
    }

    @Test
    public void whenNoOptionsAreSet_thenDataDirPropertiesEqualDefaultValues() {
        Config config = new Config();
        assertThat(config.appName, equalTo(config.defaultAppName));
        assertThat(config.userDataDir, equalTo(config.defaultUserDataDir));
        assertThat(config.appDataDir, equalTo(config.defaultAppDataDir));
        assertThat(config.getConfigFile(), equalTo(config.defaultConfigFile));
    }

    @Test
    public void whenAppNameOptionIsSet_thenDataDirPropertiesReflectItsValue() {
        Config config = configWithOpts(opt(APP_NAME, "My-Bisq"));
        assertThat(config.appName, equalTo("My-Bisq"));
        assertThat(config.userDataDir, equalTo(config.defaultUserDataDir));
        assertThat(config.appDataDir, equalTo(new File(config.userDataDir, "My-Bisq")));
        assertThat(config.getConfigFile(), equalTo(new File(config.appDataDir, DEFAULT_CONFIG_FILE_NAME)));
    }

    @Test
    public void whenAppDataDirOptionIsSet_thenDataDirPropertiesReflectItsValue() throws IOException {
        File appDataDir = Files.createTempDirectory("myapp").toFile();
        Config config = configWithOpts(opt(APP_DATA_DIR, appDataDir));
        assertThat(config.appName, equalTo(config.defaultAppName));
        assertThat(config.userDataDir, equalTo(config.defaultUserDataDir));
        assertThat(config.appDataDir, equalTo(appDataDir));
        assertThat(config.getConfigFile(), equalTo(new File(config.appDataDir, DEFAULT_CONFIG_FILE_NAME)));
    }

    @Test
    public void whenUserDataDirOptionIsSet_thenDataDirPropertiesReflectItsValue() throws IOException {
        File userDataDir = Files.createTempDirectory("myuserdata").toFile();
        Config config = configWithOpts(opt(USER_DATA_DIR, userDataDir));
        assertThat(config.appName, equalTo(config.defaultAppName));
        assertThat(config.userDataDir, equalTo(userDataDir));
        assertThat(config.appDataDir, equalTo(new File(userDataDir, config.defaultAppName)));
        assertThat(config.getConfigFile(), equalTo(new File(config.appDataDir, DEFAULT_CONFIG_FILE_NAME)));
    }

    @Test
    public void whenAppNameAndAppDataDirOptionsAreSet_thenDataDirPropertiesReflectTheirValues() throws IOException {
        File appDataDir = Files.createTempDirectory("myapp").toFile();
        Config config = configWithOpts(opt(APP_NAME, "My-Bisq"), opt(APP_DATA_DIR, appDataDir));
        assertThat(config.appName, equalTo("My-Bisq"));
        assertThat(config.userDataDir, equalTo(config.defaultUserDataDir));
        assertThat(config.appDataDir, equalTo(appDataDir));
        assertThat(config.getConfigFile(), equalTo(new File(config.appDataDir, DEFAULT_CONFIG_FILE_NAME)));
    }

    @Test
    public void whenOptionIsSetAtCommandLineAndInConfigFile_thenCommandLineValueTakesPrecedence() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(APP_NAME, "Bisq-configFileValue"));
        }
        Config config = configWithOpts(opt(APP_NAME, "Bisq-commandLineValue"));
        assertThat(config.appName, equalTo("Bisq-commandLineValue"));
    }

    // With the usual umask 022 a directory gets rwxr-xr-x by default. A start with --help ends after Config, before
    // the node restricts the data directory, and leaves the directories behind.
    @Test
    public void theDataDirectoryAndItsDirectoriesAreOwnerOnlyFromTheirCreation(@TempDir Path tmp) throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path parent = tmp.resolve("share");
        Path appDataDir = parent.resolve("Bisq");

        Config config = configWithOpts(opt(APP_DATA_DIR, appDataDir), opt(HELP));

        Set<PosixFilePermission> ownerOnly = PosixFilePermissions.fromString("rwx------");
        for (File dir : List.of(config.appDataDir, config.walletDir.getParentFile(), config.keyStorageDir,
                config.storageDir, config.torDir, config.walletDir)) {
            assertThat(dir.toString(), Files.getPosixFilePermissions(dir.toPath()), equalTo(ownerOnly));
        }
        // A parent which is created on the way is no part of the data directory and keeps the default mode
        Path reference = Files.createDirectory(tmp.resolve("reference"));
        assertThat(Files.getPosixFilePermissions(parent), equalTo(Files.getPosixFilePermissions(reference)));
    }

    // The path names the directory Bisq, which is owner-only, and the parent share keeps the default mode
    @Test
    public void aDataDirectoryPathEndingInDotNamesTheOwnerOnlyDirectory(@TempDir Path tmp) throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path appDataDir = tmp.resolve("share/Bisq");

        Config config = configWithOpts(opt(APP_DATA_DIR, appDataDir + File.separator + "."), opt(HELP));

        assertThat(config.appDataDir.getName(), equalTo("."));
        assertThat(Files.getPosixFilePermissions(appDataDir), equalTo(PosixFilePermissions.fromString("rwx------")));
        Path reference = Files.createDirectory(tmp.resolve("reference"));
        assertThat(Files.getPosixFilePermissions(appDataDir.getParent()),
                equalTo(Files.getPosixFilePermissions(reference)));
    }

    // As after a start as root, which leaves a network directory that the user cannot enter. A ConfigException reaches
    // the user in a dialog, other exceptions only the standard error.
    @Test
    public void whenNetworkDirectoryCannotBeEntered_thenConfigExceptionIsThrown(@TempDir Path tmp) throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path networkDir = Files.createDirectories(tmp.resolve("Bisq/btc_mainnet"));
        Files.setPosixFilePermissions(networkDir, PosixFilePermissions.fromString("---------"));
        try {
            // Root can enter it
            assumeTrue(networkDir.toFile().listFiles() == null);

            Exception exception = assertThrows(ConfigException.class,
                    () -> configWithOpts(opt(APP_DATA_DIR, networkDir.getParent())));

            assertTrue(exception.getMessage().contains(networkDir.toString()));
        } finally {
            Files.setPosixFilePermissions(networkDir, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    public void whenAccessToTheParentOfAppDataDirIsDenied_thenConfigExceptionIsThrown(@TempDir Path tmp)
            throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path parent = Files.createDirectory(tmp.resolve("share"));
        Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            // Root can write in it
            assumeFalse(Files.isWritable(parent));

            Exception exception = assertThrows(ConfigException.class,
                    () -> configWithOpts(opt(APP_DATA_DIR, parent.resolve("Bisq"))));

            assertTrue(exception.getMessage().contains(parent.toString()));
        } finally {
            Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    public void whenUnrecognizedOptionIsSet_thenConfigExceptionIsThrown() {
        Exception exception = assertThrows(ConfigException.class, () -> configWithOpts(opt("bogus")));

        String expectedMessage = "problem parsing option 'bogus': bogus is not a recognized option";
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    @Test
    public void whenTorControlPortOptionIsSet_thenConfigExceptionIsThrown() {
        Exception exception = assertThrows(ConfigException.class, () -> configWithOpts(opt(TOR_CONTROL_PORT, 9051)));

        assertTrue(exception.getMessage().contains("option 'torControlPort' is not supported anymore"));
        assertTrue(exception.getMessage().contains("external_tor.config"));
    }

    @Test
    public void theTorSandboxIsOnUnlessTheOptionTurnsItOff() {
        assertTrue(new Config().useTorSandbox);
        assertFalse(configWithOpts(opt(USE_TOR_SANDBOX, "false")).useTorSandbox);
    }

    @Test
    public void theTorSandboxAllowsNoPluggableTransportsUnlessTheOptionAllowsThem() {
        assertFalse(new Config().allowPluggableTransportsInTorSandbox);
        assertTrue(configWithOpts(opt(ALLOW_PLUGGABLE_TRANSPORTS_IN_TOR_SANDBOX, "true"))
                .allowPluggableTransportsInTorSandbox);
    }

    @Test
    public void recordsWhetherTheCommandLineSetsTheTorrcOptions() throws IOException {
        // Torrc entries which make Tor start a program or load a library are accepted only from the command line
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(TORRC_OPTIONS, "AvoidDiskWrites 1"));
        }
        Config fromConfigFile = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertThat(fromConfigFile.torrcOptions, equalTo("AvoidDiskWrites 1"));
        assertFalse(fromConfigFile.torrcOptionsSetOnCommandLine);
        assertFalse(fromConfigFile.torrcFileSetOnCommandLine);

        Config fromCommandLine = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()),
                opt(TORRC_OPTIONS, "AvoidDiskWrites 0"));
        assertThat(fromCommandLine.torrcOptions, equalTo("AvoidDiskWrites 0"));
        assertTrue(fromCommandLine.torrcOptionsSetOnCommandLine);
    }

    @Test
    public void onlyTheCommandLineOptionOfPluggableTransportsOverridesTheSwitch() throws IOException {
        // The switch of the Tor network settings writes the option into the config file
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(ALLOW_PLUGGABLE_TRANSPORTS_IN_TOR_SANDBOX, "true"));
        }
        Config fromConfigFile = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertTrue(fromConfigFile.allowPluggableTransportsInTorSandbox);
        assertFalse(fromConfigFile.allowPluggableTransportsInTorSandboxSetOnCommandLine);

        Config fromCommandLine = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()),
                opt(ALLOW_PLUGGABLE_TRANSPORTS_IN_TOR_SANDBOX, "false"));
        assertFalse(fromCommandLine.allowPluggableTransportsInTorSandbox);
        assertTrue(fromCommandLine.allowPluggableTransportsInTorSandboxSetOnCommandLine);

        assertFalse(new Config().allowPluggableTransportsInTorSandboxSetOnCommandLine);
    }

    @Test
    public void onlyTheCommandLineOptionOfTheTorSandboxOverridesTheConfigFile() throws IOException {
        // The popup of an unusable sandbox writes the option into the config file
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(USE_TOR_SANDBOX, "false"));
        }
        Config fromConfigFile = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertFalse(fromConfigFile.useTorSandbox);
        assertFalse(fromConfigFile.useTorSandboxSetOnCommandLine);

        Config fromCommandLine = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()),
                opt(USE_TOR_SANDBOX, "true"));
        assertTrue(fromCommandLine.useTorSandbox);
        assertTrue(fromCommandLine.useTorSandboxSetOnCommandLine);

        Config defaults = new Config();
        assertTrue(defaults.useTorSandbox);
        assertFalse(defaults.useTorSandboxSetOnCommandLine);
    }

    @Test
    public void onWhonixTheTorControlOptionsOfTheWhonixGuideAreIgnored() {
        // On a Whonix-Workstation the Tor library uses the Tor of the Whonix-Gateway and never starts its own Tor.
        File configFile = new File("bisq.properties");
        File torDir = new File("tor");
        Config.checkUnsupportedTorControlOptions(List.of(TOR_CONTROL_PORT, TOR_CONTROL_PASSWORD), configFile, torDir,
                true, false);

        Exception exception = assertThrows(ConfigException.class, () ->
                Config.checkUnsupportedTorControlOptions(List.of(TOR_CONTROL_PORT, TOR_CONTROL_PASSWORD), configFile,
                        torDir, false, false));
        assertTrue(exception.getMessage().contains("option 'torControlPort' is not supported anymore"));
    }

    // On a Whonix-Gateway the Tor library refuses to start and names the Workstation. An error about
    // external_tor.config would come first and send the user the wrong way.
    @Test
    public void onAWhonixGatewayTheTorControlOptionsOfTheWhonixGuideAreIgnoredToo() {
        Config.checkUnsupportedTorControlOptions(List.of(TOR_CONTROL_PORT, TOR_CONTROL_PASSWORD),
                new File("bisq.properties"), new File("tor"), true, true);
    }

    @Test
    public void whenTorControlUseSafeCookieAuthFlagIsSet_thenConfigExceptionIsThrown() {
        Exception exception = assertThrows(ConfigException.class,
                () -> configWithOpts(opt(TOR_CONTROL_USE_SAFE_COOKIE_AUTH)));

        assertTrue(exception.getMessage().contains("option 'torControlUseSafeCookieAuth' is not supported anymore"));
    }

    @Test
    public void whenTorControlOptionIsSetInConfigFile_thenConfigExceptionIsThrown() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(TOR_CONTROL_HOST, "bisq-tor"));
        }
        Exception exception = assertThrows(ConfigException.class,
                () -> configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath())));

        assertTrue(exception.getMessage().contains("option 'torControlHost' is not supported anymore"));
        // The users of the desktop application set it in the config file and have to find it there
        assertTrue(exception.getMessage().contains(configFile.getAbsolutePath()));
    }

    @Test
    public void whenUnrecognizedOptionIsSetInConfigFile_thenNoExceptionIsThrown() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption("bogusOption", "bogusValue"));
            writer.println(new ConfigFileOption(APP_NAME, "BisqTest"));
        }
        Config config = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertThat(config.appName, equalTo("BisqTest"));
    }

    @Test
    public void whenOptionFileArgumentDoesNotExist_thenConfigExceptionIsThrown() {
        String filepath = getProperty("os.name").startsWith("Windows") ? "C:\\does\\not\\exist" : "/does/not/exist";
        Exception exception = assertThrows(ConfigException.class, () -> configWithOpts(opt(TORRC_FILE, filepath)));

        String expectedMessage = format("problem parsing option 'torrcFile': File [%s] does not exist", filepath);
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    @Test
    public void whenConfigFileOptionIsSetToNonExistentFile_thenConfigExceptionIsThrown() {
        String filepath = getProperty("os.name").startsWith("Windows") ? "C:\\no\\such\\bisq.properties" : "/no/such/bisq.properties";
        Exception exception = assertThrows(ConfigException.class, () -> configWithOpts(opt(CONFIG_FILE, filepath)));

        String expectedMessage = format("The specified config file '%s' does not exist", filepath);
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    @Test
    public void whenConfigFileOptionIsSetInConfigFile_thenConfigExceptionIsThrown() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(CONFIG_FILE, "/tmp/other.bisq.properties"));
        }
        Exception exception = assertThrows(ConfigException.class, () -> configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath())));

        String expectedMessage = format("The '%s' option is disallowed in config files", CONFIG_FILE);
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    @Test
    public void whenConfigFileOptionIsSetToExistingFile_thenConfigFilePropertyReflectsItsValue() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        Config config = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertThat(config.getConfigFile(), equalTo(configFile));
    }

    @Test
    public void whenConfigFileOptionIsSetToRelativePath_thenThePathIsPrefixedByAppDataDir() throws IOException {
        File configFile = createTempFile("my-bisq", ".properties").toFile();
        File appDataDir = configFile.getParentFile();
        String relativeConfigFilePath = configFile.getName();
        Config config = configWithOpts(opt(APP_DATA_DIR, appDataDir), opt(CONFIG_FILE, relativeConfigFilePath));
        assertThat(config.getConfigFile(), equalTo(configFile));
    }

    @Test
    public void whenAppNameIsSetInConfigFile_thenDataDirPropertiesReflectItsValue() throws IOException {
        File configFile = File.createTempFile("bisq", "properties");
        try (PrintWriter writer = new PrintWriter(configFile)) {
            writer.println(new ConfigFileOption(APP_NAME, "My-Bisq"));
        }
        Config config = configWithOpts(opt(CONFIG_FILE, configFile.getAbsolutePath()));
        assertThat(config.appName, equalTo("My-Bisq"));
        assertThat(config.userDataDir, equalTo(config.defaultUserDataDir));
        assertThat(config.appDataDir, equalTo(new File(config.userDataDir, config.appName)));
        assertThat(config.getConfigFile(), equalTo(configFile));
    }

    @Test
    public void whenBannedBtcNodesOptionIsSet_thenBannedBtcNodesPropertyReturnsItsValue() {
        Config config = configWithOpts(opt(BANNED_BTC_NODES, "foo.onion:8333,bar.onion:8333"));
        assertThat(config.bannedBtcNodes, contains("foo.onion:8333", "bar.onion:8333"));
    }

    @Test
    public void whenTrustedFullDaoNodesOptionIsSet_thenTrustedFullDaoNodesPropertyReturnsItsValue() {
        String node1 = "trusted1.onion:8000@abc123";
        String node2 = "trusted2.onion:8000@def456";
        Config config = configWithOpts(opt(BSQ_BLOCK_PROVIDERS, node1 + "," + node2));

        assertThat(new Config().bsqBlockProviders, is(List.of()));
        assertThat(config.bsqBlockProviders, contains(node1, node2));
    }

    @Test
    public void whenSkipBsqBlockProvidersSignatureVerificationOptionIsSet_thenPropertyReturnsItsValue() {
        Config defaultConfig = new Config();
        Config enabledConfig = configWithOpts(opt(SKIP_BSQ_BLOCK_PROVIDERS_SIGNATURE_VERIFICATION, true));
        Config disabledConfig = configWithOpts(opt(SKIP_BSQ_BLOCK_PROVIDERS_SIGNATURE_VERIFICATION, false));

        assertFalse(defaultConfig.skipBsqBlockProvidersSignatureVerification);
        assertFalse(defaultConfig.skipBsqBlockProvidersSignatureVerificationOptionSetExplicitly);
        assertTrue(enabledConfig.skipBsqBlockProvidersSignatureVerification);
        assertTrue(enabledConfig.skipBsqBlockProvidersSignatureVerificationOptionSetExplicitly);
        assertFalse(disabledConfig.skipBsqBlockProvidersSignatureVerification);
        assertTrue(disabledConfig.skipBsqBlockProvidersSignatureVerificationOptionSetExplicitly);
    }

    @Test
    public void whenHelpOptionIsSet_thenIsHelpRequestedIsTrue() {
        assertFalse(new Config().helpRequested);
        assertTrue(configWithOpts(opt(HELP)).helpRequested);
    }

    @Test
    public void whenIgnorePopupsInDevModeOptionIsSet_thenIgnorePopupsInDevModePropertyReflectsItsValue() {
        assertTrue(new Config().ignorePopupsInDevMode);
        assertFalse(configWithOpts(opt(IGNORE_POPUPS_IN_DEV_MODE, false)).ignorePopupsInDevMode);
    }

    @Test
    public void whenPauseUntilNoticeAnsweredOptionIsSet_thenPropertyReflectsItsValue() {
        assertNull(new Config().pauseUntilNoticeAnswered);
        assertFalse(configWithOpts(opt(PAUSE_UNTIL_NOTICE_ANSWERED, false)).pauseUntilNoticeAnswered);
        assertTrue(configWithOpts(opt(PAUSE_UNTIL_NOTICE_ANSWERED, true)).pauseUntilNoticeAnswered);
        assertTrue(configWithOpts(opt(PAUSE_UNTIL_NOTICE_ANSWERED, "TRUE")).pauseUntilNoticeAnswered);
    }

    // Any other text would count as false and carry on with new trades
    @Test
    public void whenPauseUntilNoticeAnsweredOptionIsNeitherTrueNorFalse_thenConfigExceptionIsThrown() {
        for (String value : List.of("yes", "1", "ture", "")) {
            Exception exception = assertThrows(ConfigException.class,
                    () -> configWithOpts(opt(PAUSE_UNTIL_NOTICE_ANSWERED, value)), value);
            assertTrue(exception.getMessage().contains(PAUSE_UNTIL_NOTICE_ANSWERED), exception.getMessage());
        }
    }

    @Test
    public void whenAcceptTermsOptionIsSet_thenAcceptTermsPropertyReflectsItsValue() {
        assertFalse(new Config().acceptTerms);
        assertTrue(configWithOpts(opt(ACCEPT_TERMS, true)).acceptTerms);
    }

    @Test
    public void whenIgnoreNetworkFilterOptionIsSet_thenIgnoreNetworkFilterPropertyReflectsItsValue() {
        assertFalse(new Config().ignoreNetworkFilter);
        assertTrue(configWithOpts(opt(IGNORE_NETWORK_FILTER, true)).ignoreNetworkFilter);
    }

    @Test
    public void whenIgnoreDenyListOptionIsSet_thenIgnoreDenyListPropertyReflectsItsValue() {
        assertFalse(new Config().ignoreDenyList);
        assertTrue(configWithOpts(opt(IGNORE_DENY_LIST, true)).ignoreDenyList);
    }

    @Test
    public void whenDenyListResourceOptionIsSet_thenDenyListResourcePropertyReflectsItsValue() {
        assertThat(new Config().denyListResource, is(emptyString()));
        assertThat(configWithOpts(opt(DENY_LIST_RESOURCE, "denylist/btc_regtest_e2e.denylist")).denyListResource,
                equalTo("denylist/btc_regtest_e2e.denylist"));
    }

    @Test
    public void whenDaoStateHashChainSerializationOptionsAreSet_thenPropertiesReflectTheirValues() {
        Config defaultConfig = new Config();
        assertFalse(defaultConfig.verifyDaoStateHashChainSerialization);
        assertFalse(defaultConfig.dumpDaoStateHashChainSerialization);
        assertFalse(defaultConfig.dumpDaoStateHashCheckpoints);
        assertFalse(defaultConfig.verifyBlindVoteEncryptedVotesSerialization);
        assertFalse(defaultConfig.verifyBlindVoteEncryptedMeritListSerialization);

        Config config = configWithOpts(
                opt(VERIFY_DAO_STATE_HASH_CHAIN_SERIALIZATION, true),
                opt(DUMP_DAO_STATE_HASH_CHAIN_SERIALIZATION, true),
                opt(DUMP_DAO_STATE_HASH_CHECKPOINTS, true),
                opt(VERIFY_BLIND_VOTE_ENCRYPTED_VOTES_SERIALIZATION, true),
                opt(VERIFY_BLIND_VOTE_ENCRYPTED_MERIT_LIST_SERIALIZATION, true));
        assertTrue(config.verifyDaoStateHashChainSerialization);
        assertTrue(config.dumpDaoStateHashChainSerialization);
        assertTrue(config.dumpDaoStateHashCheckpoints);
        assertTrue(config.verifyBlindVoteEncryptedVotesSerialization);
        assertTrue(config.verifyBlindVoteEncryptedMeritListSerialization);
    }

    @Test
    public void whenP2PDataLimitOptionsAreUnset_thenDefaultValuesAreUsed() {
        Config config = new Config();
        assertThat(config.getDataRequestHandlerMaxEntries, equalTo(DEFAULT_GET_DATA_REQUEST_HANDLER_MAX_ENTRIES));
        assertThat(config.tradeStatistics3MaxItems, equalTo(DEFAULT_TRADE_STATISTICS_MAX_ITEMS));
        assertThat(config.p2pDataStorageMaxSize, equalTo(0D));
        assertFalse(config.p2pDataStorageMaxSizeOptionSetExplicitly);
    }

    @Test
    public void mainnetSignedWitnessOptionRequiresDevPrivilegeKeys() {
        assertFalse(new Config().allowMainnetSignedWitnessesWithDevPrivilegeKeys);
        assertFalse(configWithOpts(opt(ALLOW_MAINNET_SIGNED_WITNESSES_WITH_DEV_PRIVILEGE_KEYS, true))
                .allowMainnetSignedWitnessesWithDevPrivilegeKeys);
        assertFalse(configWithOpts(opt(USE_DEV_PRIVILEGE_KEYS, true))
                .allowMainnetSignedWitnessesWithDevPrivilegeKeys);
        assertTrue(configWithOpts(
                opt(USE_DEV_PRIVILEGE_KEYS, true),
                opt(ALLOW_MAINNET_SIGNED_WITNESSES_WITH_DEV_PRIVILEGE_KEYS, true))
                .allowMainnetSignedWitnessesWithDevPrivilegeKeys);
    }

    @Test
    public void whenP2PDataLimitOptionsAreSet_thenPropertiesReflectTheirValues() {
        try {
            Config config = configWithOpts(
                    opt(GET_DATA_REQUEST_HANDLER_MAX_ENTRIES, 1234),
                    opt(TRADE_STATISTICS_MAX_ITEMS, 5678),
                    opt(P2P_DATA_STORAGE_MAX_SIZE, 7_000_000D));
            assertThat(config.getDataRequestHandlerMaxEntries, equalTo(1234));
            assertThat(config.tradeStatistics3MaxItems, equalTo(5678));
            assertThat(config.p2pDataStorageMaxSize, equalTo(7_000_000D));
            assertTrue(config.p2pDataStorageMaxSizeOptionSetExplicitly);
        } finally {
            new Config();
        }
    }

    @Test
    public void whenApiHostOptionIsUnset_thenApiHostIsTheLoopbackAddress() {
        Config config = new Config();
        assertThat(config.apiHost, equalTo("127.0.0.1"));
    }

    @Test
    public void whenApiHostOptionIsSet_thenApiHostPropertyReflectsItsValue() {
        Config config = configWithOpts(opt(API_HOST, "0.0.0.0"));
        assertThat(config.apiHost, equalTo("0.0.0.0"));
    }

    @Test
    public void whenConfigIsConstructed_thenNoConsoleOutputSideEffectsShouldOccur() {
        PrintStream outOrig = System.out;
        PrintStream errOrig = System.err;
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        try (PrintStream outTest = new PrintStream(outBytes);
             PrintStream errTest = new PrintStream(errBytes)) {
            System.setOut(outTest);
            System.setErr(errTest);
            new Config();
            assertThat(outBytes.toString(), is(emptyString()));
            assertThat(errBytes.toString(), is(emptyString()));
        } finally {
            System.setOut(outOrig);
            System.setErr(errOrig);
        }
    }

    @Test
    public void whenConfigIsConstructed_thenAppDataDirAndSubdirsAreCreated() {
        Config config = new Config();
        assertTrue(config.appDataDir.exists());
        assertTrue(config.keyStorageDir.exists());
        assertTrue(config.storageDir.exists());
        assertTrue(config.torDir.exists());
        assertTrue(config.walletDir.exists());
    }

    @Test
    public void whenAppDataDirCannotBeCreated_thenUncheckedIoExceptionIsThrown() throws IOException {
        // set a userDataDir that is actually a file so appDataDir cannot be created
        Exception exception = assertThrows(UncheckedIOException.class, () -> {
            File aFile = createTempFile("A", "File").toFile();
            configWithOpts(opt(USER_DATA_DIR, aFile));
        });

        String expectedMessage = "could not be created";
        String actualMessage = exception.getMessage();

        assertTrue(actualMessage.contains(expectedMessage));
    }

    @Test
    public void whenAppDataDirIsSymbolicLink_thenAppDataDirCreationIsNoOp() throws IOException {
        Path parentDir = Files.createTempDirectory("parent");
        Path targetDir = parentDir.resolve("target");
        Path symlink = parentDir.resolve("symlink");
        Files.createDirectory(targetDir);
        try {
            Files.createSymbolicLink(symlink, targetDir);
        } catch (Throwable ex) {
            // An error occurred trying to create a symbolic link, likely because the
            // operating system (e.g. Windows) does not support it, so we abort the test.
            return;
        }
        configWithOpts(opt(APP_DATA_DIR, symlink));
    }


    // seednode/bisq.env gives the network in lower case
    @Test
    public void whenBaseCurrencyNetworkIsNotInUpperCase_thenItIsParsedAlsoInATurkishDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));

            assertThat(configWithOpts(opt(BASE_CURRENCY_NETWORK, "btc_mainnet")).getBaseCurrencyNetwork(),
                    is(BaseCurrencyNetwork.BTC_MAINNET));
            assertThat(configWithOpts(opt(BASE_CURRENCY_NETWORK, "Btc_Mainnet")).getBaseCurrencyNetwork(),
                    is(BaseCurrencyNetwork.BTC_MAINNET));
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }


    // == TEST SUPPORT FACILITIES ========================================================

    static Config configWithOpts(Opt... opts) {
        String[] args = new String[opts.length];
        for (int i = 0; i < opts.length; i++)
            args[i] = opts[i].toString();
        return new Config(args);
    }

    static Opt opt(String name) {
        return new Opt(name);
    }

    static Opt opt(String name, Object arg) {
        return new Opt(name, arg.toString());
    }

    static class Opt {
        private final String name;
        private final String arg;

        public Opt(String name) {
            this(name, null);
        }

        public Opt(String name, String arg) {
            this.name = name;
            this.arg = arg;
        }

        @Override
        public String toString() {
            return format("--%s%s", name, arg != null ? ("=" + arg) : "");
        }
    }
}
