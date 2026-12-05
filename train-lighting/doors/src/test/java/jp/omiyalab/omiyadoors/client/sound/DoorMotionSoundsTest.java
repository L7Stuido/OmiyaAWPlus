package jp.omiyalab.omiyadoors.client.sound;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import io.netty.buffer.Unpooled;
import jp.omiyalab.omiyadoors.animation.ActivationMode;
import jp.omiyalab.omiyadoors.animation.BezierCurve;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorKeyframe;
import jp.omiyalab.omiyadoors.animation.DoorPart;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.DoorVec3;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import jp.omiyalab.omiyadoors.network.TimedDoorSoundPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DoorMotionSoundsTest {
    private final DoorSoundBatch<String> batch = new DoorSoundBatch<>();
    private final List<String> played = new ArrayList<>();

    private DoorDefinition door(String name) {
        var original = DoorPart.defaultPart();
        var keys = List.of(
            DoorKeyframe.start(DoorVec3.ZERO, DoorVec3.ZERO, BezierCurve.DEFAULT).withSound(DoorSound.VANILLA),
            new DoorKeyframe(.5F, null, null, null, DoorSound.VANILLA),
            DoorKeyframe.end(DoorVec3.ZERO, DoorVec3.ZERO).withSound(DoorSound.VANILLA));
        return new DoorDefinition(name, null, 20, ActivationMode.BOTH, false, BezierCurve.DEFAULT,
            List.of(original.withKeys(keys)));
    }

    @Test
    void independentCopiesChooseNearestAndIgnoreLateDuplicatesOfThatAction() {
        var model = door("MT");
        for (int i = 12; i >= 1; i--) {
            var copy = DoorDefinition.load(model.saveCompact());
            batch.offer(copy, 30, true, -1, DoorSound.VANILLA, i * i, 30, "door " + i);
        }
        batch.flush(30, played::add);
        batch.offer(model, 30, true, -1, DoorSound.VANILLA, 1, 35, "late");
        batch.flush(35, played::add);
        assertEquals(List.of("door 1"), played);
    }

    @Test
    void distinctActionsModelsAndCuesRemainAudible() {
        var a = door("MT");
        var b = door("T");
        batch.offer(a, 9, true, -1, DoorSound.VANILLA, 1, 9, "open");
        batch.offer(a, 9, false, -1, DoorSound.VANILLA, 1, 9, "close");
        batch.offer(b, 9, true, -1, DoorSound.VANILLA, 1, 9, "other door");
        batch.offer(a, 9, true, .5F, DoorSound.VANILLA, 1, 9, "middle");
        batch.offer(a, 9, true, .5F, new DoorSound("", null, .8F, 1.5F), 1, 9, "other pitch");
        batch.offer(a, 10, true, -1, DoorSound.VANILLA, 1, 10, "next opening");
        batch.flush(10, played::add);
        assertEquals(List.of("open", "close", "other door", "middle", "other pitch", "next opening"), played);
    }

    @Test
    void outOfRangeAndExpiredSoundsDoNotWaitForThePlayer() {
        var model = door("MT");
        batch.offer(model, 1, true, -1, DoorSound.VANILLA, 17 * 17, 1, "outside");
        batch.flush(1, played::add);
        batch.offer(model, 2, false, -1, DoorSound.VANILLA, 1, 2, "stale");
        batch.flush(50, played::add);
        assertTrue(played.isEmpty());
        batch.offer(model, 51, true, -1, new DoorSound("", null, 2, 1), 24 * 24, 51, "louder door");
        batch.flush(51, played::add);
        assertEquals(List.of("louder door"), played);
    }

    @Test
    void continuousTicksEmitOnDepartureInBothDirections() {
        var model = door("MT");
        var keys = new ArrayList<Float>();
        var opening = new DoorMotionSounds.Cursor(0, 100, true);
        for (int i = 1; i <= 20; i++) {
            assertEquals(i < 20, opening.advance(100 + i, i / 20.0, model, k -> keys.add(k.at())));
        }
        var closing = new DoorMotionSounds.Cursor(1, 120, false);
        for (int i = 1; i <= 20; i++) {
            closing.advance(120 + i, 1.0 - i / 20.0, model, k -> keys.add(k.at()));
        }
        assertEquals(List.of(0F, .5F, 1F, .5F), keys);
    }

    @Test
    void resumingAtRestOrReversingMidwayNeverReplaysSkippedKeys() {
        var model = door("MT");
        var keys = new ArrayList<Float>();
        var opened = new DoorMotionSounds.Cursor(.2, 5, true);
        assertFalse(opened.advance(40, 1, model, k -> keys.add(k.at())));
        var closing = new DoorMotionSounds.Cursor(.6, 41, false);
        closing.advance(42, .4, model, k -> keys.add(k.at()));
        closing.advance(42, .4, model, k -> keys.add(k.at()));
        assertEquals(List.of(.5F), keys);
    }

    @Test
    void importedOggCopiesOfOneDoorCollapseForEachListenerIndependently() throws IOException {
        var sound = new DoorSound("open.ogg", SoundPayload.compress("OggS open".getBytes(StandardCharsets.US_ASCII)), 1, 1);
        var door = new DoorDefinition("MT", null, 20, ActivationMode.BOTH, false, BezierCurve.DEFAULT,
            List.of(DoorPart.defaultPart()), sound, DoorSound.VANILLA);
        var copy = DoorDefinition.load(door.save());
        var secondListener = new DoorSoundBatch<String>();
        batch.offer(door, 1, true, -1, sound, 4, 1, "left");
        batch.offer(copy, 1, true, -1, copy.openSound(), 9, 1, "right");
        secondListener.offer(door, 1, true, -1, sound, 9, 1, "left");
        secondListener.offer(copy, 1, true, -1, copy.openSound(), 4, 1, "right");
        batch.flush(1, played::add);
        secondListener.flush(1, played::add);
        assertEquals(List.of("left", "right"), played);
    }

    @Test
    void serverCueExpiresExactlyWhenAnimationEndsIncludingReversals() {
        var cue = new TimedDoorSoundPayload(BlockPos.ZERO, false, 100, .6F);
        assertFalse(cue.finishedAt(99, 20));
        assertFalse(cue.finishedAt(119, 20));
        assertTrue(cue.finishedAt(120, 20));
        assertTrue(cue.finishedAt(400, 20));
    }

    @Test
    void timedNetworkCueRoundTripsWithServerTickAndMidMotionPosition() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var cue = new TimedDoorSoundPayload(new BlockPos(8, -12, 27), true, 8_765_432L, .35F);
            TimedDoorSoundPayload.STREAM_CODEC.encode(buffer, cue);
            assertEquals(cue, TimedDoorSoundPayload.STREAM_CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }
}
