/**
 * 跨模块写回调用（M2 作为调用方）：审批通过 → {@code RoomBlockRequest(BLOCK)} 调 M1
 * 锁定教室时段；驳回/超时 → {@code RELEASE}。写回失败走 outbox 表 + 定时重试（不引 MQ）。
 * 对应需求：RX-01；契约见 docs/api/README.md。
 */
package edu.fudan.campus.classroom.integration;
