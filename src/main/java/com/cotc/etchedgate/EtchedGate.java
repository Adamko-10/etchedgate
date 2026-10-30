package com.cotc.etchedgate;

import com.mojang.logging.LogUtils;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

/**
 * Etched Gate: staff approval for the audio links players put on Etched discs and radios.
 * The gate itself is {@link Gate}; decisions are kept in {@link GateStore}.
 */
@Mod(EtchedGate.MOD_ID)
public class EtchedGate {
    public static final String MOD_ID = "etchedgate";
    public static final Logger LOGGER = LogUtils.getLogger();
    /** Ops at this level skip the gate and can decide requests. */
    public static final int STAFF_PERMISSION_LEVEL = 2;
    public static final int MAX_PENDING_PER_PLAYER = 3;

    private static volatile MinecraftServer server;
    private static volatile GateStore store;

    public EtchedGate(IEventBus modBus, ModContainer container) {
        NeoForge.EVENT_BUS.addListener(EtchedGate::onServerStarted);
        NeoForge.EVENT_BUS.addListener(EtchedGate::onServerStopping);
        NeoForge.EVENT_BUS.addListener(EtchedGateCommands::register);
        NeoForge.EVENT_BUS.addListener(EtchedGate::onPlayerLoggedOut);
    }

    private static void onServerStarted(ServerStartedEvent event) {
        server = event.getServer();
        DimensionDataStorage data = event.getServer().overworld().getDataStorage();
        store = data.get(GateStore.FACTORY, GateStore.FILE_ID);
        if (store == null) {
            // worlds from before the rename keep their lists: copy data/etchgate.dat into data/etchedgate.dat
            GateStore old = data.get(GateStore.FACTORY, GateStore.OLD_FILE_ID);
            HolderLookup.Provider registries = event.getServer().registryAccess();
            store = old == null ? new GateStore() : GateStore.load(old.save(new CompoundTag(), registries), registries);
            store.setDirty();
            data.set(GateStore.FILE_ID, store);
            if (old != null) {
                LOGGER.info("[EtchedGate] carried over the lists saved by Etch Gate (data/etchgate.dat)");
            }
        }
        LOGGER.info("[EtchedGate] armed - {} approved, {} denied, {} awaiting review",
                store.approvedList().size(), store.deniedList().size(), store.pendingRequests().size());
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        server = null;
        store = null;
        Gate.clear();
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Gate.forget(event.getEntity().getUUID());
    }

    @Nullable
    public static MinecraftServer server() {
        return server;
    }

    @Nullable
    public static GateStore store() {
        return store;
    }

    /**
     * Staff: ops (permission level 2+) and, since 1.0.1, the owner of a singleplayer or LAN world, who isn't an op when
     * cheats are off (their own links would otherwise wait for staff that doesn't exist).
     */
    public static boolean isStaff(ServerPlayer player) {
        return player.hasPermissions(STAFF_PERMISSION_LEVEL) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    public static MutableComponent prefix() {
        return Component.literal("[EtchedGate] ").withStyle(ChatFormatting.DARK_AQUA);
    }

    public static void tellPlayer(ServerPlayer player, Component body) {
        player.sendSystemMessage(prefix().append(body));
    }

    /** Tells every online op about a new request, with clickable Approve / Deny buttons. */
    public static void notifyStaff(GateStore.Request request) {
        MinecraftServer srv = server;
        if (srv == null) {
            return;
        }
        Component line = prefix()
                .append(Component.literal(request.playerName()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" wants to use a music URL (#" + request.id() + ")").withStyle(ChatFormatting.GRAY));
        Component urlLine = Component.literal("  " + Urls.forDisplay(request.url())).withStyle(style -> style
                .withColor(ChatFormatting.YELLOW)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(Urls.forDisplay(request.url())))));
        Component buttons = Component.literal("  ")
                .append(button("[Approve]", ChatFormatting.GREEN, "/etchedgate approve " + request.id(), "Let anyone use this link"))
                .append(Component.literal(" "))
                .append(button("[Deny]", ChatFormatting.RED, "/etchedgate deny " + request.id(), "Block this link for everyone"));
        for (ServerPlayer staff : srv.getPlayerList().getPlayers()) {
            if (isStaff(staff)) {
                staff.sendSystemMessage(line);
                staff.sendSystemMessage(urlLine);
                staff.sendSystemMessage(buttons);
            }
        }
        LOGGER.info("[EtchedGate] request #{} from {}: {}", request.id(), request.playerName(), Urls.forDisplay(request.url()));
    }

    private static Component button(String label, ChatFormatting color, String command, String tooltip) {
        return Component.literal(label).withStyle(style -> style
                .withColor(color)
                .withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(tooltip))));
    }
}
