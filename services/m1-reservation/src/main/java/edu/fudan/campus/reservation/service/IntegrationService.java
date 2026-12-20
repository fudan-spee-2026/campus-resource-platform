package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.error.M1ErrorCode;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.contract.RoomBlockRequest;
import edu.fudan.campus.common.contract.SeatOffShelfRequest;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 跨模块占用裁决（RX-01/RX-02）。
 *
 * <p>权威粒度 = 教室×日期×小时段（room_allocation_fact，A03）；座位明细仅 BLOCK 时点快照。
 * 幂等：refId / workOrderId 唯一，重复请求返回首次结果（A06）；拒绝记录走独立事务存活（见
 * {@link AllocationCommandLogger}）。
 *
 * 从 refId 解析归属。已释放申请的迟到占用命令不再生效。
 */
@Service
public class IntegrationService {

    private final RoomAllocationFactMapper factMapper;
    private final RoomBlockSeatSnapshotMapper snapshotMapper;
    private final RepairOffShelfMapper repairMapper;
    private final SeatOccupationMapper occupationMapper;
    private final SeatMapper seatMapper;
    private final RoomService roomService;
    private final ReservationService reservationService;
    private final AllocationCommandLogger commandLogger;

    public IntegrationService(RoomAllocationFactMapper factMapper,
                              RoomBlockSeatSnapshotMapper snapshotMapper,
                              RepairOffShelfMapper repairMapper,
                              SeatOccupationMapper occupationMapper,
                              SeatMapper seatMapper,
                              RoomService roomService,
                              ReservationService reservationService,
                              AllocationCommandLogger commandLogger) {
        this.factMapper = factMapper;
        this.snapshotMapper = snapshotMapper;
        this.repairMapper = repairMapper;
        this.occupationMapper = occupationMapper;
        this.seatMapper = seatMapper;
        this.roomService = roomService;
        this.reservationService = reservationService;
        this.commandLogger = commandLogger;
    }

    // ---------- M2 → M1：整教室 BLOCK / RELEASE（RX-01） ----------

    /** 事务覆盖"事实写入+快照"保证全有或全无（A05）；拒绝记录走 REQUIRES_NEW 不受回滚影响。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public BlockOutcome block(RoomBlockRequest request) {
        roomService.lock(request.roomId());
        RoomAllocationCommand seen = commandLogger.findByRefId(request.refId());
        if (seen != null) {
            if (!seen.getRoomId().equals(request.roomId()) || !seen.getDate().equals(request.date())
                    || !seen.getAction().equals(request.action().name())
                    || !seen.getHourSlots().replace(" ", "").equals(commandLogger.toJson(request.hourSlots())))
                throw new BusinessException(M1ErrorCode.IDEMPOTENT_PAYLOAD_MISMATCH);
            if (RoomAllocationCommand.RESULT_REJECTED.equals(seen.getResult())) {
                // 重放被拒命令：复现原拒绝（同错误码 + HTTP 409），不得静默返回 200
                throw new BusinessException(codeOf(seen.getErrorCode()));
            }
            // 幂等重放：返回首次结果（APPLIED→ALREADY_APPLIED），状态取当前权威
            return BlockOutcome.replay(seen, allocationStatus(parseAllocationRef(request.refId())));
        }
        if (request.action() == RoomBlockRequest.BlockAction.BLOCK) {
            if (commandLogger.released(parseAllocationRef(request.refId())))
                return new BlockOutcome(request.refId(), "ALREADY_APPLIED", 2, "RELEASED");
            return applyBlock(request);
        }
        return applyRelease(request);
    }

    /** 记录的错误码 → 枚举（重放拒绝时复现）。 */
    private M1ErrorCode codeOf(Integer code) {
        for (M1ErrorCode e : M1ErrorCode.values()) {
            if (e.getCode() == code) {
                return e;
            }
        }
        return M1ErrorCode.RESOURCE_CONFLICT;
    }

    private BlockOutcome applyBlock(RoomBlockRequest request) {
        Room room = roomService.requireEnabledRoom(request.roomId());
        List<Integer> slots = normalizedSlots(request);
        String allocationRef = parseAllocationRef(request.refId());

        // 资源校验（A03：以 BLOCK 时当前状态为准，不信任 M2 提交时预检）
        List<Seat> activeSeats = seatMapper.selectList(new LambdaQueryWrapper<Seat>()
                .eq(Seat::getRoomId, room.getId())
                .eq(Seat::getStatus, Seat.STATUS_ENABLED));
        if (activeSeats.isEmpty()) {
            throw rejected(request, allocationRef, M1ErrorCode.NO_ACTIVE_SEATS);
        }
        int open = room.getOpenTime().getHour();
        int close = room.getCloseTime().getHour() == 0 ? 24 : room.getCloseTime().getHour();
        for (int slot : slots) {
            if (slot < open || slot + 1 > close) {
                throw rejected(request, allocationRef, M1ErrorCode.OUT_OF_OPEN_HOURS);
            }
        }
        // 冲突裁决（A05：不挤占既有占用，返回冲突由 M2 决定驳回/改期）
        for (int slot : slots) {
            if (countOtherAllocation(room.getId(), request.date(), slot, allocationRef) > 0
                    || countPersonalOccupation(room.getId(), request.date(), slot) > 0) {
                throw rejected(request, allocationRef, M1ErrorCode.RESOURCE_CONFLICT);
            }
        }
        if (countActiveRepair(room.getId()) > 0) {
            throw rejected(request, allocationRef, M1ErrorCode.RESOURCE_CONFLICT);
        }

        applyFacts(request, room, allocationRef, slots, activeSeats);
        logCommand(request, allocationRef, RoomAllocationCommand.RESULT_APPLIED, null);
        return new BlockOutcome(request.refId(), RoomAllocationCommand.RESULT_APPLIED, 1,
                RoomAllocationFact.STATE_BLOCKED);
    }

    /** 写入权威事实 + 座位明细快照；并发竞争由 UNIQUE(room_id,date,hour_slot) 兜底。 */
    private void applyFacts(RoomBlockRequest request, Room room, String allocationRef,
                              List<Integer> slots, List<Seat> activeSeats) {
        for (int slot : slots) {
            RoomAllocationFact fact = factMapper.selectOne(new LambdaQueryWrapper<RoomAllocationFact>()
                    .eq(RoomAllocationFact::getRoomId, room.getId())
                    .eq(RoomAllocationFact::getDate, request.date())
                    .eq(RoomAllocationFact::getHourSlot, slot));
            try {
                if (fact == null) {
                    fact = new RoomAllocationFact();
                    fact.setAllocationRef(allocationRef);
                    fact.setRoomId(room.getId());
                    fact.setDate(request.date());
                    fact.setHourSlot(slot);
                    fact.setState(RoomAllocationFact.STATE_BLOCKED);
                    fact.setVersion(1);
                    factMapper.insert(fact);
                } else {
                    // 同归属或已释放的槽位：置为本次 BLOCK
                    fact.setAllocationRef(allocationRef);
                    fact.setState(RoomAllocationFact.STATE_BLOCKED);
                    fact.setVersion(1);
                    factMapper.updateById(fact);
                }
            } catch (DuplicateKeyException e) {
                throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "教室时段占用竞争落败");
            }
            for (Seat seat : activeSeats) {
                RoomBlockSeatSnapshot snapshot = new RoomBlockSeatSnapshot();
                snapshot.setRefId(request.refId());
                snapshot.setRoomId(room.getId());
                snapshot.setDate(request.date());
                snapshot.setHourSlot(slot);
                snapshot.setSeatId(seat.getId());
                snapshotMapper.insert(snapshot);
            }
        }
    }

    private BlockOutcome applyRelease(RoomBlockRequest request) {
        roomService.requireRoom(request.roomId());
        String allocationRef = parseAllocationRef(request.refId());
        List<Integer> slots = normalizedSlots(request);
        for (int slot : slots) {
            RoomAllocationFact fact = factMapper.selectOne(new LambdaQueryWrapper<RoomAllocationFact>()
                    .eq(RoomAllocationFact::getRoomId, request.roomId())
                    .eq(RoomAllocationFact::getDate, request.date())
                    .eq(RoomAllocationFact::getHourSlot, slot)
                    .eq(RoomAllocationFact::getAllocationRef, allocationRef));
            if (fact != null && RoomAllocationFact.STATE_BLOCKED.equals(fact.getState())) {
                fact.setState(RoomAllocationFact.STATE_RELEASED); // tombstone（A06）
                fact.setVersion(2);
                factMapper.updateById(fact);
            }
        }
        // 释放不存在的归属也记录命令（幂等取消版本，A06）
        logCommand(request, allocationRef, RoomAllocationCommand.RESULT_APPLIED, null);
        return new BlockOutcome(request.refId(), RoomAllocationCommand.RESULT_APPLIED, 2,
                RoomAllocationFact.STATE_RELEASED);
    }

    /** A09：按归属查当前权威状态。仅 M2 服务身份可查。 */
    public BlockOutcome allocationStatus(String allocationRef) {
        List<RoomAllocationFact> facts = factMapper.selectList(
                new LambdaQueryWrapper<RoomAllocationFact>()
                        .eq(RoomAllocationFact::getAllocationRef, allocationRef));
        if (facts.isEmpty()) {
            return new BlockOutcome(allocationRef, RoomAllocationCommand.RESULT_STALE, 0, "NONE");
        }
        boolean anyBlocked = facts.stream()
                .anyMatch(f -> RoomAllocationFact.STATE_BLOCKED.equals(f.getState()));
        int version = facts.stream().mapToInt(RoomAllocationFact::getVersion).max().orElse(0);
        String status = anyBlocked ? RoomAllocationFact.STATE_BLOCKED : RoomAllocationFact.STATE_RELEASED;
        return new BlockOutcome(allocationRef, RoomAllocationCommand.RESULT_STALE, version, status);
    }

    // ---------- M3 → M1：维修下架 / 恢复（RX-02） ----------

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public String offShelf(SeatOffShelfRequest request) {
        roomService.lock(request.roomId());
        RepairOffShelf existing = repairMapper.selectOne(new LambdaQueryWrapper<RepairOffShelf>()
                .eq(RepairOffShelf::getWorkOrderId, request.workOrderId()));
        if (existing != null && !existing.getRoomId().equals(request.roomId()))
            throw new BusinessException(CommonErrorCode.CONFLICT);
        if (request.action() == SeatOffShelfRequest.OffShelfAction.OFF_SHELF) {
            if (existing != null) {
                return "ALREADY_APPLIED"; // 幂等：工单重复请求返回首次结果
            }
            Room room = roomService.requireRoom(request.roomId());
            // 只保护尚未结束的占用。历史时段保留用于统计。
            Long occupied = occupationMapper.selectCount(new LambdaQueryWrapper<SeatOccupation>()
                    .eq(SeatOccupation::getRoomId, room.getId())
                    .apply("TIMESTAMPADD(HOUR,hour_slot+1,date)>{0}", java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"))));
            Long blocked = factMapper.selectCount(new LambdaQueryWrapper<RoomAllocationFact>()
                    .eq(RoomAllocationFact::getRoomId, room.getId())
                    .eq(RoomAllocationFact::getState, RoomAllocationFact.STATE_BLOCKED)
                    .apply("TIMESTAMPADD(HOUR,hour_slot+1,date)>{0}", java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"))));
            if (occupied > 0 || blocked > 0) {
                throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT,
                        "该教室存在已确认占用，请人工协调");
            }
            RepairOffShelf row = new RepairOffShelf();
            row.setRoomId(room.getId());
            row.setWorkOrderId(request.workOrderId());
            row.setState(RepairOffShelf.STATE_OFF_SHELF);
            repairMapper.insert(row);
            reservationService.cancelFutureByRoom(room.getId(), Booking.CANCEL_REPAIR,
                    NotificationOutbox.TYPE_REPAIR_CANCELLED);
            return "APPLIED";
        }
        // RESTORE
        if (existing == null) {
            RepairOffShelf tombstone = new RepairOffShelf();
            tombstone.setRoomId(request.roomId());
            tombstone.setWorkOrderId(request.workOrderId());
            tombstone.setState(RepairOffShelf.STATE_RESTORED);
            repairMapper.insert(tombstone);
            return "ALREADY_APPLIED";
        }
        if (existing.getState() == RepairOffShelf.STATE_RESTORED) {
            return "ALREADY_APPLIED";
        }
        existing.setState(RepairOffShelf.STATE_RESTORED);
        repairMapper.updateById(existing);
        return "APPLIED";
    }

    // ---------- 内部工具 ----------

    private long countOtherAllocation(Long roomId, LocalDate date, int slot, String allocationRef) {
        return factMapper.selectCount(new LambdaQueryWrapper<RoomAllocationFact>()
                .eq(RoomAllocationFact::getRoomId, roomId)
                .eq(RoomAllocationFact::getDate, date)
                .eq(RoomAllocationFact::getHourSlot, slot)
                .eq(RoomAllocationFact::getState, RoomAllocationFact.STATE_BLOCKED)
                .ne(RoomAllocationFact::getAllocationRef, allocationRef));
    }

    private long countPersonalOccupation(Long roomId, LocalDate date, int slot) {
        return occupationMapper.selectCount(new LambdaQueryWrapper<SeatOccupation>()
                .eq(SeatOccupation::getRoomId, roomId)
                .eq(SeatOccupation::getDate, date)
                .eq(SeatOccupation::getHourSlot, slot));
    }

    private long countActiveRepair(Long roomId) {
        return repairMapper.selectCount(new LambdaQueryWrapper<RepairOffShelf>()
                .eq(RepairOffShelf::getRoomId, roomId)
                .eq(RepairOffShelf::getState, RepairOffShelf.STATE_OFF_SHELF));
    }

    private List<Integer> normalizedSlots(RoomBlockRequest request) {
        List<Integer> slots = request.hourSlots();
        if (slots == null || slots.isEmpty()) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "hourSlots 不能为空");
        }
        for (Integer slot : slots) {
            if (slot == null || slot < 0 || slot > 23) {
                throw new BusinessException(CommonErrorCode.BAD_REQUEST, "hourSlot 须在 0-23");
            }
        }
        return slots;
    }

    /** 从 refId 解析（m2:<id>:... → m2:<id>）。 */
    private String parseAllocationRef(String refId) {
        if (refId != null && refId.startsWith("m2:")) {
            int second = refId.indexOf(':', 3);
            if (second > 0) {
                return refId.substring(0, second);
            }
        }
        return refId;
    }

    private BusinessException rejected(RoomBlockRequest request, String allocationRef, M1ErrorCode code) {
        logCommand(request, allocationRef, RoomAllocationCommand.RESULT_REJECTED, code.getCode());
        return new BusinessException(code);
    }

    private void logCommand(RoomBlockRequest request, String allocationRef, String result, Integer errorCode) {
        if (errorCode != null) {
            commandLogger.rejection(request, allocationRef, errorCode);
            return;
        }
        commandLogger.log(request.refId(), allocationRef, request.roomId(), request.date(),
                commandLogger.toJson(request.hourSlots()), request.action().name(),
                commandLogger.toJson(request), result, errorCode);
    }

    /** BLOCK/RELEASE 统一响应（A04 候选结构，待快照冻结后上移 common/contract）。 */
    public record BlockOutcome(String refId, String result, int effectiveVersion, String occupancyStatus) {

        static BlockOutcome replay(RoomAllocationCommand command, BlockOutcome current) {
            String result = RoomAllocationCommand.RESULT_APPLIED.equals(command.getResult())
                    ? RoomAllocationCommand.RESULT_ALREADY_APPLIED
                    : command.getResult();
            return new BlockOutcome(command.getRefId(), result,
                    current.effectiveVersion(), current.occupancyStatus());
        }
    }
}
