package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static edu.fudan.campus.maintenance.repair.WorkOrderActor.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkOrderServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-04T03:04:05.123456Z");
    private WorkOrderStore store;
    private RoomDirectory rooms;
    private WorkOrderService service;
    private final WorkOrderActor reporter = actor("2001", REPORT, READ_SELF);

    @BeforeEach
    void setUp() {
        store = mock(WorkOrderStore.class); // Only the persistence port, not the service under test.
        rooms = mock(RoomDirectory.class);
        service = new WorkOrderService(store, rooms, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void creationRequiresPermissionBeforeAnyDependencyAccess() {
        assertCode(() -> service.create(actor("2001", READ_SELF), command("r1")), CommonErrorCode.FORBIDDEN);
        verifyNoInteractions(store, rooms);
    }

    @Test
    void forwardsValidatedSnapshotAndMillisecondClockToAtomicStore() {
        var room = new RoomDirectory.RoomSnapshot(101, "A101");
        when(rooms.requireRoom(101)).thenReturn(room);
        var command = new CreateWorkOrder(101, "  灯具故障\n需要检修  ", "r1");
        service.create(reporter, command);
        verify(store).create(reporter, command, room, Instant.parse("2026-11-04T03:04:05.123Z"));
        assertThat(command.description()).isEqualTo("灯具故障\n需要检修");
    }

    @Test
    void replayDoesNotRequireRoomDirectoryToBeAvailable() {
        var existing = order("2001", null, command("r1"));
        when(store.findByRequest("2001", "r1")).thenReturn(Optional.of(existing));
        assertThat(service.create(reporter, command("r1"))).isSameAs(existing);
        verifyNoInteractions(rooms);
        verify(store, never()).create(any(), any(), any(), any());
    }

    @Test
    void changedPayloadOnSameKeyIsConflictWithoutCallingRoomDirectory() {
        when(store.findByRequest("2001", "r1"))
                .thenReturn(Optional.of(order("2001", null, command("r1"))));
        assertCode(() -> service.create(reporter, new CreateWorkOrder(102, "灯坏了", "r1")),
                CommonErrorCode.CONFLICT);
        verifyNoInteractions(rooms);
    }

    @Test
    void roomFailureAndMismatchedRoomNeverReachPersistence() {
        when(rooms.requireRoom(101)).thenThrow(new IllegalStateException("directory unavailable"));
        assertThatThrownBy(() -> service.create(reporter, command("r1"))).isInstanceOf(IllegalStateException.class);
        verify(store, never()).create(any(), any(), any(), any());
        doReturn(new RoomDirectory.RoomSnapshot(102, "A102")).when(rooms).requireRoom(101);
        assertThatThrownBy(() -> service.create(reporter, command("r1"))).isInstanceOf(IllegalStateException.class);
        verify(store, never()).create(any(), any(), any(), any());
    }

    @Test
    void detailIsVisibleToOwnerCurrentAssigneeAndReaderOfAll() {
        var order = order("2001", "3001", command("r1"));
        when(store.findDetails(1)).thenReturn(Optional.of(new WorkOrderDetails(order, List.of())));
        assertThat(service.detail(reporter, 1).order()).isEqualTo(order);
        assertThat(service.detail(actor("3001", READ_ASSIGNED), 1).order()).isEqualTo(order);
        assertThat(service.detail(actor("4001", READ_ALL), 1).order()).isEqualTo(order);
        assertCode(() -> service.detail(actor("2002", READ_SELF), 1), CommonErrorCode.NOT_FOUND);
        assertCode(() -> service.detail(actor("3002", READ_ASSIGNED), 1), CommonErrorCode.NOT_FOUND);
        assertCode(() -> service.detail(actor("3001", READ_SELF), 1), CommonErrorCode.NOT_FOUND);
    }

    @Test
    void missingAndInvisibleObjectsHaveSameError() {
        assertCode(() -> service.detail(reporter, 999), CommonErrorCode.NOT_FOUND);
        assertCode(() -> service.detail(actor("2001", REPORT), 1), CommonErrorCode.FORBIDDEN);
        assertCode(() -> service.detail(reporter, 0), CommonErrorCode.BAD_REQUEST);
    }

    @Test
    void scopesRequireTheirOwnPermissionAndDefaultToSelf() {
        var self = new WorkOrderQuery(null, null, null, 1, 20);
        assertThat(self.scope()).isEqualTo(WorkOrderQuery.Scope.SELF);
        service.list(reporter, self);
        verify(store).search(reporter, self);
        assertCode(() -> service.list(reporter, new WorkOrderQuery(WorkOrderQuery.Scope.ALL, null, null, 1, 20)),
                CommonErrorCode.FORBIDDEN);
        assertCode(() -> service.list(reporter, new WorkOrderQuery(WorkOrderQuery.Scope.ASSIGNED, null, null, 1, 20)),
                CommonErrorCode.FORBIDDEN);
        verify(store, times(1)).search(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n\t"})
    void rejectsBlankDescriptions(String description) {
        assertCode(() -> new CreateWorkOrder(101, description, "r1"), CommonErrorCode.BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "with space", "line\nbreak", "中文"})
    void requestKeysUseDocumentedAsciiAlphabet(String key) {
        assertCode(() -> new CreateWorkOrder(101, "故障", key), CommonErrorCode.BAD_REQUEST);
    }

    @Test
    void validatesLimitsByUnicodeCodePointsAndKeepsKeyCaseSignificant() {
        assertThat(new CreateWorkOrder(101, "灯".repeat(2000), "x".repeat(64)).description()).hasSize(2000);
        assertThatCode(() -> new CreateWorkOrder(101, "😀".repeat(2000), "r1")).doesNotThrowAnyException();
        assertCode(() -> new CreateWorkOrder(101, "😀".repeat(2001), "r1"), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new CreateWorkOrder(101, "故障", "x".repeat(65)), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new CreateWorkOrder(0, "故障", "r1"), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new CreateWorkOrder(101, null, "r1"), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new CreateWorkOrder(101, "故障", null), CommonErrorCode.BAD_REQUEST);
        assertThat(new CreateWorkOrder(101, " 故障 ", "A").requestHash())
                .isEqualTo(new CreateWorkOrder(101, "故障", "B").requestHash())
                .isNotEqualTo(new CreateWorkOrder(102, "故障", "A").requestHash())
                .isNotEqualTo(new CreateWorkOrder(101, "另一故障", "A").requestHash());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "01", "-1", "user", "9223372036854775808"})
    void rejectsNonCanonicalOrOverflowUserIds(String id) {
        assertThatThrownBy(() -> actor(id, REPORT)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void permissionsCannotBeGrantedByMutatingInputSet() {
        var permissions = new HashSet<>(Set.of(READ_SELF));
        var actor = new WorkOrderActor("2001", null, permissions);
        permissions.add(READ_ALL);
        assertCode(() -> actor.require(READ_ALL), CommonErrorCode.FORBIDDEN);
    }

    @Test
    void paginationRejectsInvalidLimitsWithoutIntegerOverflow() {
        assertCode(() -> new WorkOrderQuery(null, null, null, 0, 20), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new WorkOrderQuery(null, null, null, 1, 0), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new WorkOrderQuery(null, null, null, 1, 101), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new WorkOrderQuery(null, null, 0L, 1, 20), CommonErrorCode.BAD_REQUEST);
        assertThat(new WorkOrderQuery(null, null, null, Integer.MAX_VALUE, 100).offset())
                .isEqualTo(214748364600L);
    }

    private static CreateWorkOrder command(String key) {
        return new CreateWorkOrder(101, "灯坏了", key);
    }

    private static WorkOrderActor actor(String id, String... permissions) {
        return new WorkOrderActor(id, "测试用户", Set.of(permissions));
    }

    private static WorkOrder order(String reporter, String assignee, CreateWorkOrder command) {
        return new WorkOrder(1, command.roomId(), "A101", reporter, "测试用户", assignee,
                command.description(), command.clientRequestId(), command.requestHash(),
                WorkOrderStatus.REPORTED, 0, NOW, null, null);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action,
                                   CommonErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
