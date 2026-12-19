package com.hybrizat.crndisplaynext;

import com.hybrizat.crndisplaynext.display.ModDisplayTypesExt;
import com.hybrizat.crndisplaynext.client.FontLoader;
import com.hybrizat.crndisplaynext.client.TextureHolderSweeper;
import net.minecraft.client.Minecraft;
import com.hybrizat.crndisplaynext.network.CacheListPayload;
import com.hybrizat.crndisplaynext.network.FetchImagePayload;
import com.hybrizat.crndisplaynext.network.ImageDataPayload;
import com.hybrizat.crndisplaynext.network.RequestCachePayload;
import com.hybrizat.crndisplaynext.network.RequestThroughTerminusPayload;
import com.hybrizat.crndisplaynext.network.ThroughTerminusPayload;
import com.hybrizat.crndisplaynext.network.VisConnectionsPayload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(CRNDisplayNextMod.MOD_ID)
public class CRNDisplayNextMod {

    public static final String MOD_ID = "crndisplaynext";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    public CRNDisplayNextMod(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("CRN Display Native Extended initializing...");
        modEventBus.addListener(this::registerPayloads);
        modEventBus.addListener(this::setup);
        modEventBus.addListener(this::clientSetup);
    }

    private void setup(FMLCommonSetupEvent event) {
        // Display-type registry must be populated on BOTH sides — the dedicated
        // server needs the DisplayTypeResourceKey objects (and settings factory)
        // to persist/read NBT and to resolve the jre_graphics type.
        event.enqueueWork(ModDisplayTypesExt::init);
        LOGGER.info("CRN Display Native Extended common setup complete.");
    }

    private void clientSetup(FMLClientSetupEvent event) {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(TextureHolderSweeper::onLevelTick);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(TextureHolderSweeper::onLogout);
        event.enqueueWork(() -> {
            FontLoader.init(Minecraft.getInstance().gameDirectory);
            LOGGER.info("CRN Display Native Extended: client setup complete.");
        });
    }

    private void registerPayloads(RegisterPayloadHandlersEvent event) {
        final PayloadRegistrar registrar = event.registrar(MOD_ID);
        // Setting the image URL is NOT done with a packet of our own: the picker writes
        // into the GraphicsDisplaySettings instance the settings window holds, and CRN's
        // own ADVANCED_DISPLAY_UPDATE_PACKET ships it. That packet distinguishes a plain
        // block from a contraption, which a hand-rolled "pos -> getBlockEntity" path
        // cannot do (a materialised carriage's display has no block entity in the
        // player's level, so such a write was silently dropped).
        registrar.playToServer(RequestCachePayload.TYPE,
            RequestCachePayload.CODEC, RequestCachePayload::handle);
        registrar.playToClient(CacheListPayload.TYPE,
            CacheListPayload.CODEC, CacheListPayload::handle);
        registrar.playToServer(FetchImagePayload.TYPE,
            FetchImagePayload.CODEC, FetchImagePayload::handle);
        registrar.playToClient(ImageDataPayload.TYPE,
            ImageDataPayload.CODEC, ImageDataPayload::handle);
        // Platform/station boards carry no journey snapshot, so the through-service
        // terminus has to be resolved server-side against the live backend.
        registrar.playToServer(RequestThroughTerminusPayload.TYPE,
            RequestThroughTerminusPayload.CODEC, RequestThroughTerminusPayload::handle);
        registrar.playToClient(ThroughTerminusPayload.TYPE,
            ThroughTerminusPayload.CODEC, ThroughTerminusPayload::handle);
        // Older peers can still use CRN's full board query.
        var vis = registrar.optional();
        vis.playToServer(VisConnectionsPayload.Request.TYPE,
            VisConnectionsPayload.Request.CODEC, VisConnectionsPayload.Request::handle);
        vis.playToClient(VisConnectionsPayload.TYPE,
            VisConnectionsPayload.CODEC, VisConnectionsPayload::handle);
        LOGGER.info("CRN Display Native Extended packets registered.");
    }
}
