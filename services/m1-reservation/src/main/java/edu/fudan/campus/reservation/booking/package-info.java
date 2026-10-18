/**
 * 座位预约：整点预约、冲突检测（单次 ≤4h，参数可调）、历史查询与再次预约、
 * 预约及座位利用统计。冲突防护 = 应用层预检 + {@code seat_id+date+hour_slot}
 * 唯一索引兜底；占用记录携带 {@code source}（SELF / M2_APPROVAL / M3_REPAIR）。
 * 对应需求：R1-02、R1-06、R1-07、RX-03。
 */
package edu.fudan.campus.reservation.booking;
