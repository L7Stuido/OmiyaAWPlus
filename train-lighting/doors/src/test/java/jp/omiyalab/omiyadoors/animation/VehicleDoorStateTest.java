package jp.omiyalab.omiyadoors.animation;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VehicleDoorStateTest {
    @Test void lateWholeVehicleSamplesLeaveAnUnchangedLeafInMotion() {
        var server=create();
        var client=create();
        server.manual("front",5000);
        var opening=server.save(5000);
        client.synchronize(opening,20);
        assertFalse(client.synchronize(opening,25));
        server.manual("rear",5001);
        assertTrue(client.synchronize(server.save(5001),28));
        assertEquals(.425,client.progress("front",28.5),1e-9);
        assertEquals(.0125,client.progress("rear",28.5),1e-9);
        server.manual("front",5010);
        client.synchronize(server.save(5010),30);
        assertTrue(client.closing("front"));
        var closing=server.save(5010);
        client.synchronize(closing,32);
        assertEquals(.375,client.progress("front",32.5),1e-9);
        server.tick(5013,(id,from,next)->true);
        client.synchronize(server.save(5013),33);
        double held=client.progress("front",34);
        assertEquals(held,client.progress("front",45));
        server.tick(5020,(id,from,next)->false);
        client.synchronize(server.save(5020),46);
        assertEquals(held-.05,client.progress("front",47),1e-9);
    }

    private VehicleDoorState create() {
        return new VehicleDoorState(
                List.of(new VehicleDoorState.Door("front", 20, true), new VehicleDoorState.Door("rear", 40, false)),
                List.of(new VehicleDoorState.Group("all", List.of("front", "rear"), true, false),
                        new VehicleDoorState.Group("frontOnly", List.of("front"), true, true)));
    }

    @Test void repeatedLevelsAndDisconnect() {
        var state = create();
        assertEquals(15, state.closedSignal("all"));
        assertTrue(state.input("all", true, 10));
        assertEquals(0, state.closedSignal("all"));
        assertFalse(state.input("all", true, 14));
        assertEquals(.5, state.progress("front", 20));
        state.input("frontOnly", false, 20);
        state.input("all", false, 20);
        assertEquals(.75, state.progress("front", 25));
        assertEquals(.125, state.progress("rear", 25));
        state.input("all", null, 25);
        state.input("frontOnly", null, 25);
        state.tick(50, (id, from, to) -> false);
        assertEquals(1, state.progress("front", 50));
        assertEquals(0, state.progress("rear", 50));
        assertFalse(state.moving());
    }

    @Test void clampAndSnapshotRestoreAreIndependent() {
        var state = create();
        state.input("all", true, 10);
        state.tick(50, (id, from, to) -> false);
        state.input("all", false, 50);
        state.tick(57, (id, from, to) -> true);
        assertEquals(.7, state.progress("front", 120), 1e-8);
        var copy = create();
        copy.restore(state.save(58), 5000);
        assertEquals(.7, copy.progress("front", 5050), 1e-8);
        copy.tick(5001, (id, from, to) -> false);
        assertEquals(.65, copy.progress("front", 5002), 1e-8);
        assertEquals(.7, state.progress("front", 10000), 1e-8);
        copy.tick(5050, (id, from, to) -> false);
        assertEquals(15, copy.closedSignal("all"));
    }

    @Test void restoredOverlappingInputsAreResolvedOnceWithoutSound() {
        var state = create();
        state.manual("front", 0);
        var saved = state.save(10);
        state.restore(saved, 100);
        var calls = new java.util.ArrayList<String>();
        state.listen((id, time, from, open, paused, start) -> calls.add(id));
        // Normal group says close, inverted group has a connected zero and says open.
        assertFalse(state.restoreInputs(java.util.Map.of("all", false, "frontOnly", false), 100));
        assertEquals(.75, state.progress("front", 105));
        assertTrue(calls.isEmpty());
        assertTrue(state.restoreInputs(java.util.Map.of("all", false), 105));
        assertEquals(.5, state.progress("front", 110));
        assertTrue(calls.isEmpty());
        assertFalse(state.input("all", false, 110));
        assertTrue(state.input("all", true, 110));
        assertEquals(List.of("front", "rear"), calls);
        state.restore(saved, 200);
        assertFalse(state.restoreInputs(java.util.Map.of(), 200));
        assertEquals(.75, state.progress("front", 205));
    }

    @Test void manualRestrictionAndUnknownMember() {
        var state = new VehicleDoorState(List.of(new VehicleDoorState.Door("leaf", 20, false)),
                List.of(new VehicleDoorState.Group("a", List.of("leaf", "missing"), false, false),
                        new VehicleDoorState.Group("empty", List.of(), true, false)));
        assertFalse(state.manual("leaf", 5));
        assertEquals(0, state.closedSignal("a"));
        assertEquals(0, state.closedSignal("empty"));
    }

    @Test void pinchResumeAndSnapshotNeverReplayActionStart() {
        var state = create();
        var cues = new java.util.ArrayList<String>();
        state.listen((door, tick, pos, open, paused, playStart) ->
                cues.add(open + "/" + paused + "/" + playStart));
        state.manual("front", 0);
        state.tick(20, (door, from, next) -> false);
        state.manual("front", 20);
        state.tick(26, (door, from, next) -> true);
        state.tick(27, (door, from, next) -> true);
        state.restore(state.save(27), 100);
        state.tick(101, (door, from, next) -> false);
        state.tick(130, (door, from, next) -> false);
        assertEquals(List.of("true/false/true", "false/false/true", "false/true/false", "false/false/false"), cues);
        assertTrue(DoorTimeline.reached(0, .1, 0, true));
        assertTrue(DoorTimeline.reached(.9, 1, 1, false));
        assertTrue(DoorTimeline.reached(.1, 0, 0, false));
        assertFalse(DoorTimeline.reached(.5, .4, .5f, false));
    }
}
