/**
 * 跨模块写回调用（M3 作为调用方）：工单维修中 → {@code SeatOffShelfRequest(OFF_SHELF)} 调 M1
 * 整间下架；验收通过 → {@code RESTORE}。写回失败走 outbox 表 + 定时重试（不引 MQ）。
 * 对应需求：RX-02；契约见 docs/api/README.md。
 */
package edu.fudan.campus.maintenance.integration;
