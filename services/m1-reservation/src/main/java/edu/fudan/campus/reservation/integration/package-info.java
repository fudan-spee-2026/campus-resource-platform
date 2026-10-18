/**
 * 跨模块状态写回入口（M1 作为被调用方）：
 * 接收 M2 的 {@code RoomBlockRequest}（BLOCK/RELEASE）与
 * M3 的 {@code SeatOffShelfRequest}（OFF_SHELF/RESTORE），
 * 按幂等键防重放。对应需求：RX-01、RX-02；契约见 docs/api/README.md。
 */
package edu.fudan.campus.reservation.integration;
