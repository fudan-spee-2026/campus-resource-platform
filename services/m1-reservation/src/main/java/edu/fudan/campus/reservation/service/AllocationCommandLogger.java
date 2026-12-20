package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 占用命令流水记录。
 *
 * <p>REQUIRES_NEW：命令被拒绝（抛 BusinessException）导致外层事务回滚时，
 * 去重记录必须存活——否则同 refId 重试无法识别"首次已拒绝"（A06 幂等）。
 */
@Service
public class AllocationCommandLogger {

    private final RoomAllocationCommandMapper commandMapper;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public AllocationCommandLogger(RoomAllocationCommandMapper commandMapper) {
        this.commandMapper = commandMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rejection(edu.fudan.campus.common.contract.RoomBlockRequest request, String ref, int error) {
        log(request.refId(), ref, request.roomId(), request.date(), toJson(request.hourSlots()),
                request.action().name(), toJson(request), RoomAllocationCommand.RESULT_REJECTED, error);
    }

    public boolean released(String ref) {
        return commandMapper.selectCount(new LambdaQueryWrapper<RoomAllocationCommand>()
                .eq(RoomAllocationCommand::getAllocationRef, ref)
                .eq(RoomAllocationCommand::getAction, "RELEASE")) > 0;
    }

    public void log(String refId, String allocationRef, Long roomId, java.time.LocalDate date,
                    String hourSlotsJson, String action, String payloadJson,
                    String result, Integer errorCode) {
        RoomAllocationCommand command = new RoomAllocationCommand();
        command.setRefId(refId);
        command.setAllocationRef(allocationRef);
        command.setRoomId(roomId);
        command.setDate(date);
        command.setHourSlots(hourSlotsJson);
        command.setAction(action);
        command.setPayload(payloadJson);
        command.setResult(result);
        command.setErrorCode(errorCode);
        try {
            commandMapper.insert(command);
        } catch (DuplicateKeyException ignored) {
            // 并发重复命令：以先落库者为准
        }
    }

    public RoomAllocationCommand findByRefId(String refId) {
        return commandMapper.selectOne(new LambdaQueryWrapper<RoomAllocationCommand>()
                .eq(RoomAllocationCommand::getRefId, refId));
    }

    public String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("占用命令序列化失败", e);
        }
    }
}
