package org.ander507.packetspy.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stand-in packets: the field names are the ones of Yarn (1.21.x) and Mojang (26.x). */
class PlayerNamesTest {
    static final UUID ME = new UUID(0, 1), STEVE = new UUID(0, 2), ALEX = new UUID(0, 3), PIG = new UUID(0, 9);
    static final Object SERVER = new Object();

    static class MoveEntity { protected final int entityId; MoveEntity(int id) { entityId = id; } }
    static class MoveEntityPos extends MoveEntity { MoveEntityPos(int id) { super(id); } }
    record IdPacket(int id) { }
    record AddEntity(int id, UUID uuid) { }
    record AddEntityYarn(int entityId, UUID uuid) { }
    record RemoveEntities(List<Integer> entityIds) { }
    record Passengers(int vehicle, int[] passengers) { }
    record TakeItemYarn(int entityId, int collectorEntityId, int stackAmount) { }
    record Damage(int entityId, int sourceCauseId, int sourceDirectId) { }
    record Profile(UUID id, String name) { }
    record InfoEntry(UUID profileId, Profile profile) { }
    record InfoUpdate(List<InfoEntry> entries) { }
    record InfoRemove(List<UUID> profileIds) { }
    record PlayerChat(UUID sender) { }
    record SystemChat(Object content, boolean overlay) { }
    record Login(int playerId) { }
    record LoginYarn(int playerEntityId) { }
    record Equipment(int entity, List<Object> slots) { }
    record Health(float health) { }

    PlayerNames names;

    @BeforeEach
    void setUp() {
        names = new PlayerNames();
        names.update(SERVER, 1, ME, Map.of(1, ME, 2, STEVE, 3, ALEX), Map.of(ME, "Me_507", STEVE, "Steve", ALEX, "Alex"));
    }

    void expect(boolean me, List<String> players, String name, Object packet) {
        PlayerNames.Match match = names.match("IN", name, packet);
        assertEquals(players, List.copyOf(match.players()), name);
        assertEquals(me, match.me(), name);
    }

    @Test void entityIdInBothNameStylesAndInASuperclass() {
        expect(false, List.of("Steve"), "move_entity_pos", new MoveEntityPos(2));
        expect(false, List.of("Steve"), "set_entity_data", new IdPacket(2));
        expect(true, List.of(), "set_entity_data", new IdPacket(1));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(77));
    }

    @Test void gearChanges() {
        expect(false, List.of("Steve"), "set_equipment", new Equipment(2, List.of()));
        expect(false, List.of("Steve"), "set_equipment", new MoveEntity(2));   // Yarn: entityId
    }

    @Test void everythingSentIsMeAndSoAreYourOwnStats() {
        assertTrue(names.match("OUT", "swing", new IdPacket(5)).me());
        expect(true, List.of(), "set_health", new Health(20));
    }

    @Test void anIdFieldOnAnotherPacketMeansNothing() {
        expect(false, List.of(), "ping", new IdPacket(2));
        expect(false, List.of(), "command_suggestions", new IdPacket(2));
    }

    @Test void severalPlayersInOnePacket() {
        expect(false, List.of("Steve", "Alex"), "set_passengers", new Passengers(2, new int[]{3, 50}));
        expect(false, List.of("Alex"), "take_item_entity", new TakeItemYarn(900, 3, 1));
        expect(true, List.of("Steve"), "damage_event", new Damage(1, 2, -1));
    }

    @Test void removedPlayersAreNamedOnceThenForgotten() {
        expect(true, List.of("Steve", "Alex"), "remove_entities", new RemoveEntities(List.of(2, 3, 40, 1)));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(2));
    }

    @Test void playersAreLearnedFromPacketsToo() {
        UUID kai = new UUID(0, 4);
        expect(false, List.of("Kai"), "player_info_update", new InfoUpdate(List.of(new InfoEntry(kai, new Profile(kai, "Kai")))));
        expect(false, List.of("Kai"), "add_entity", new AddEntityYarn(8, kai));
        expect(false, List.of("Kai"), "move_entity_pos", new MoveEntityPos(8));
        expect(false, List.of(), "add_entity", new AddEntity(9, PIG));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(9));
        expect(false, List.of("Kai"), "player_info_remove", new InfoRemove(List.of(kai)));
    }

    @Test void anInfoUpdateWithoutAProfileUsesTheKnownName() {
        expect(false, List.of("Steve"), "player_info_update", new InfoUpdate(List.of(new InfoEntry(STEVE, null))));
    }

    @Test void chat() {
        expect(false, List.of("Alex"), "player_chat", new PlayerChat(ALEX));
        // Most plugin servers send chat as system messages: the name is only in the text
        expect(false, List.of("Steve"), "system_chat", new SystemChat("literal{[VIP] Steve: hi}", false));
        expect(false, List.of(), "system_chat", new SystemChat("literal{Steven and xSteve_1}", false));
        expect(true, List.of(), "system_chat", new SystemChat("Me_507 joined", false));
    }

    @Test void loginForgetsTheOldServer() {
        expect(true, List.of(), "login", new LoginYarn(500));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(2));
        expect(true, List.of(), "set_entity_data", new IdPacket(500));
        expect(false, List.of(), "player_chat", new PlayerChat(ALEX));
        names.match("IN", "login", new Login(600));
        expect(true, List.of(), "set_entity_data", new IdPacket(600));
    }

    @Test void aNewConnectionForgetsTheOldOne() {
        names.update(new Object(), 7, ME, Map.of(7, ME), Map.of(ME, "Me_507"));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(2));
        expect(true, List.of(), "move_entity_pos", new MoveEntityPos(7));
    }

    @Test void updatesKeepPlayersWhosePacketsAreStillQueued() {
        names.update(SERVER, 1, ME, Map.of(1, ME), Map.of(ME, "Me_507"));   // Steve just left
        expect(false, List.of("Steve"), "move_entity_pos", new MoveEntityPos(2));
    }

    @Test void npcAndBrokenNamesAreIgnored() {
        UUID npc = new UUID(0, 5);
        names.update(SERVER, 1, ME, Map.of(5, npc), Map.of(npc, "\u00a7aShop <b>"));
        expect(false, List.of(), "move_entity_pos", new MoveEntityPos(5));
    }

    @Test void missingOrOddFieldsNeverThrow() {
        expect(false, List.of(), "remove_entities", new Health(1));
        expect(false, List.of(), "system_chat", new SystemChat(null, false));
        expect(false, List.of(), "player_info_update", new InfoUpdate(null));
        assertFalse(names.match("IN", "player_chat", new PlayerChat(null)).me());
        assertEquals(Set.of(), names.match("IN", "resource_pack_pop", Optional.empty()).players());
    }
}
