package edu.fudan.campus.maintenance.dispatch;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.maintenance.repair.WorkOrder;
import edu.fudan.campus.maintenance.repair.WorkOrderActor;
import edu.fudan.campus.maintenance.repair.WorkOrderStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import static edu.fudan.campus.maintenance.repair.WorkOrderActor.*;
import static edu.fudan.campus.maintenance.repair.WorkOrderStatus.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkOrderDispatchServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-05T03:04:05.123456Z");
    private static final Instant FIRST = Instant.parse("2026-11-04T03:04:05.123Z");
    private static final Instant DEADLINE = FIRST.plus(Duration.ofHours(24));
    private final WorkOrderActor admin = actor("4001", DISPATCH, READ_ALL);
    private WorkOrderAssignmentStore store;
    private MaintenanceUserDirectory users;
    private WorkOrderDispatchService service;

    @BeforeEach
    void setUp() {
        store = mock(WorkOrderAssignmentStore.class); // Persistence boundary only.
        users = mock(MaintenanceUserDirectory.class); // M2 boundary, not the tested application core.
        service = new WorkOrderDispatchService(store, users, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(24));
    }

    @Test
    void requiresDispatchAndReadingPermissionBeforeAccessingDependencies() {
        assertCode(() -> service.assign(actor("4001", READ_ALL), 1, command(0)), CommonErrorCode.FORBIDDEN);
        assertCode(() -> service.assign(actor("4001", DISPATCH), 1, command(0)), CommonErrorCode.FORBIDDEN);
        verifyNoInteractions(store, users);
    }

    @Test
    void absentAndInvisibleObjectsReturnTheSameError() {
        assertCode(() -> service.assign(admin, 999, command(0)), CommonErrorCode.NOT_FOUND);
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(REPORTED, null, 0)));
        assertCode(() -> service.assign(actor("4001", DISPATCH, READ_SELF), 1, command(0)), CommonErrorCode.NOT_FOUND);
        assertCode(() -> service.assign(admin, 0, command(0)), CommonErrorCode.BAD_REQUEST);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @Test
    void staleVersionIsRejectedBeforeQualificationLookup() {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(REPORTED, null, 1)));
        assertCode(() -> service.assign(admin, 1, command(0)), CommonErrorCode.CONFLICT);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"PENDING_ACCEPTANCE", "ACCEPTED"})
    void rejectsDispatchInClosedAssignmentStages(WorkOrderStatus status) {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(status, "3001", 1)));
        assertCode(() -> service.assign(admin, 1, command(1)), CommonErrorCode.CONFLICT);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @Test
    void sameWorkerCannotGenerateAnotherAssignment() {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(ASSIGNED, "3002", 1)));
        assertCode(() -> service.assign(admin, 1, command(1)), CommonErrorCode.CONFLICT);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"ASSIGNED", "IN_PROGRESS"})
    void reassignmentRequiresANonblankReason(WorkOrderStatus status) {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(status, "3001", 1)));
        assertCode(() -> service.assign(admin, 1, new AssignWorkOrder("3002", 1, " \n\t")),
                CommonErrorCode.BAD_REQUEST);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @Test
    void firstAssignmentUsesCurrentQualificationAndMillisecondDeadlineSnapshot() {
        var before = order(REPORTED, null, 0);
        var command = new AssignWorkOrder("3002", 0, "  专业匹配  ");
        when(store.findForAssignment(1)).thenReturn(Optional.of(before));
        when(users.checkWorker("3002")).thenReturn(new MaintenanceUserDirectory.Eligibility("3002", true, true));
        var after = order(ASSIGNED, "3002", 1);
        when(store.assign(eq(before), eq(admin), eq(command), any(), any())).thenReturn(after);
        assertThat(service.assign(admin, 1, command)).isSameAs(after);
        verify(store).assign(before, admin, command, NOW.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),
                NOW.truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plus(Duration.ofHours(24)));
        assertThat(command.reason()).isEqualTo("专业匹配");
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"ASSIGNED", "IN_PROGRESS"})
    void reassignmentKeepsOriginalDeadlineEvenWithDifferentConfiguredSla(WorkOrderStatus status) {
        var before = order(status, "3001", 1);
        when(store.findForAssignment(1)).thenReturn(Optional.of(before));
        when(users.checkWorker("3002")).thenReturn(new MaintenanceUserDirectory.Eligibility("3002", true, true));
        var changedPolicy = new WorkOrderDispatchService(store, users, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(48));
        changedPolicy.assign(admin, 1, command(1));
        verify(store).assign(before, admin, command(1), NOW.truncatedTo(java.time.temporal.ChronoUnit.MILLIS), DEADLINE);
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void activeAccountAndWorkPermissionAreBothNecessary(boolean active, boolean canWork) {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(REPORTED, null, 0)));
        when(users.checkWorker("3002")).thenReturn(new MaintenanceUserDirectory.Eligibility("3002", active, canWork));
        assertCode(() -> service.assign(admin, 1, command(0)), CommonErrorCode.BAD_REQUEST);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @Test
    void unavailableDirectoryOrMismatchedResponseCannotCommitAssignment() {
        when(store.findForAssignment(1)).thenReturn(Optional.of(order(REPORTED, null, 0)));
        when(users.checkWorker("3002")).thenThrow(new IllegalStateException("M2 unavailable"));
        assertThatThrownBy(() -> service.assign(admin, 1, command(0))).isInstanceOf(IllegalStateException.class);
        doReturn(new MaintenanceUserDirectory.Eligibility("3009", true, true)).when(users).checkWorker("3002");
        assertThatThrownBy(() -> service.assign(admin, 1, command(0))).isInstanceOf(IllegalStateException.class);
        doReturn(null).when(users).checkWorker("3002");
        assertThatThrownBy(() -> service.assign(admin, 1, command(0))).isInstanceOf(IllegalStateException.class);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "0", "01", "-1", "a", "3002\n", "9223372036854775808"})
    void rejectsInvalidAssigneeIdentifiers(String id) {
        assertCode(() -> new AssignWorkOrder(id, 0, null), CommonErrorCode.BAD_REQUEST);
    }

    @Test
    void validatesVersionAndUnicodeReasonLimits() {
        assertCode(() -> new AssignWorkOrder(null, 0, null), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new AssignWorkOrder("3002", -1, null), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new AssignWorkOrder("3002", Long.MAX_VALUE, null), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> new AssignWorkOrder("3002", 0, "😀".repeat(501)), CommonErrorCode.BAD_REQUEST);
        assertThat(new AssignWorkOrder("9223372036854775807", 0, "😀".repeat(500)).reason())
                .isEqualTo("😀".repeat(500));
    }

    @Test
    void slaMustBePositiveAndPersistableAtMillisecondPrecision() {
        for (var invalid : new Duration[]{Duration.ZERO, Duration.ofSeconds(-1), Duration.ofNanos(1)}) {
            assertThatThrownBy(() -> new WorkOrderDispatchService(store, users, Clock.systemUTC(), invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void workerGuardRequiresCurrentOwnershipAndWorkPermissionEvenWithReadAll() {
        var assigned = order(IN_PROGRESS, "3002", 2);
        assertThatCode(() -> actor("3002", WORK, READ_ASSIGNED).requireCurrentWorker(assigned)).doesNotThrowAnyException();
        assertCode(() -> actor("3001", WORK, READ_ASSIGNED).requireCurrentWorker(assigned), CommonErrorCode.NOT_FOUND);
        assertCode(() -> actor("3001", WORK, READ_ALL).requireCurrentWorker(assigned), CommonErrorCode.FORBIDDEN);
        assertCode(() -> actor("3002", READ_ASSIGNED).requireCurrentWorker(assigned), CommonErrorCode.FORBIDDEN);
    }

    @Test
    void inconsistentHistoricalAssignmentFailsClosedInsteadOfInventingFirstAssignmentTime() {
        var inconsistent = new WorkOrder(1, 101, "A101", "2001", "报修人", "3001", "故障", "r1", "hash",
                ASSIGNED, 1, FIRST, null, null);
        when(store.findForAssignment(1)).thenReturn(Optional.of(inconsistent));
        assertThatThrownBy(() -> service.assign(admin, 1, command(1))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(users);
        verify(store, never()).assign(any(), any(), any(), any(), any());
    }

    private static AssignWorkOrder command(long version) {
        return new AssignWorkOrder("3002", version, "维修任务调整");
    }

    private static WorkOrder order(WorkOrderStatus status, String assignee, long version) {
        return new WorkOrder(1, 101, "A101", "2001", "报修人", assignee, "故障", "r1", "hash", status,
                version, FIRST, assignee == null ? null : FIRST, assignee == null ? null : DEADLINE);
    }

    private static WorkOrderActor actor(String id, String... permissions) {
        return new WorkOrderActor(id, "测试用户", Set.of(permissions));
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, CommonErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
