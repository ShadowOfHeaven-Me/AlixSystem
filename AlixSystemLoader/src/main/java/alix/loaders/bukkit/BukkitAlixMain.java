package alix.loaders.bukkit;

import alix.common.AlixMain;
import alix.common.MainClass;
import alix.common.logger.AlixLoggerProvider;
import alix.common.logger.LoggerAdapter;
import alix.common.logger.plugin.BukkitAlixLogger;
import alix.common.utils.file.update.FileUpdater;
import alix.common.utils.other.throwable.AlixError;
import alix.common.utils.other.throwable.AlixException;
import alix.loaders.classloader.LoaderBootstrap;
import lombok.SneakyThrows;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.logging.Logger;

@MainClass
public final class BukkitAlixMain extends JavaPlugin implements AlixLoggerProvider, AlixMain {

    public static BukkitAlixMain instance;
    public static Thread mainServerThread;
    //private static final String JAR_NAME = "AlixSystem.jar";
    private static final String BOOTSTRAP_CLASS = "shadow.Main";
    private final LoaderBootstrap bootstrap;
    //private final JarInJarClassLoader loader;
    private final LoggerAdapter loggerAdapter;
    private final Logger logger;
    //private final AlixPluginLogger alixLogger;

    @SneakyThrows
    public BukkitAlixMain() {
        AlixException.init();
        AlixError.init();
        instance = this;
        this.logger = new BukkitAlixLogger("§c[AlixSystem] §7");
        this.loggerAdapter = LoggerAdapter.createAdapter(this.logger);
        this.bootstrap = (LoaderBootstrap) Class.forName(BOOTSTRAP_CLASS).getConstructor(BukkitAlixMain.class).newInstance(this);

        saveDefaultConfig();
        FileUpdater.updateFiles();

/*        if (UpdateChecker.checkForUpdates(this)) {
            this.plugin = null;
        } else this.plugin = loader.instantiatePlugin(BOOTSTRAP_CLASS, JavaPlugin.class, this);*/
    }

    @Override
    public void onLoad() {
        mainServerThread = Thread.currentThread();
        this.bootstrap.onLoad();
    }

    @Override
    public void onEnable() {
        this.bootstrap.onEnable();
    }

    @Override
    public void onDisable() {
        this.bootstrap.onDisable();
    }

    @NotNull
    public Logger getAlixLogger() {
        return logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage("§cThis command (/" + label + ") has not been registered! Report this as a bug immediately!");
        return false;
    }

    @Override
    public LoggerAdapter getLoggerAdapter() {
        return this.loggerAdapter;
    }

    @Override
    public Path getDataFolderPath() {
        return getDataFolder().toPath();
    }

    @Override
    public LoaderBootstrap getBootstrap() {
        return bootstrap;
    }

    //loads the common module (not all classes tho)
    public ClassLoader getClassLoader0() {
        return super.getClassLoader();
    }

    public void setEnabledStatus(boolean on) {
        this.setEnabled(on);
    }
}