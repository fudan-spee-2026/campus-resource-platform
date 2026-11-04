package edu.fudan.campus.maintenance.repair.persistence;

import edu.fudan.campus.maintenance.repair.WorkOrderHistory;
import edu.fudan.campus.maintenance.repair.WorkOrderQuery;
import edu.fudan.campus.maintenance.repair.WorkOrderStatus;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Mapper
public interface WorkOrderSqlMapper {
    String FILTER = """
            <where>
              <choose>
                <when test='query.scope.name() == "SELF"'>reporter_id = #{userId}</when>
                <when test='query.scope.name() == "ASSIGNED"'>assignee_id = #{userId}</when>
                <otherwise>1 = 1</otherwise>
              </choose>
              <if test='query.status != null'>AND status = #{query.status}</if>
              <if test='query.roomId != null'>AND room_id = #{query.roomId}</if>
            </where>
            """;

    @Insert("""
            INSERT INTO work_order
                (room_id, room_name, reporter_id, reporter_name, description,
                 client_request_id, request_hash, status, version, created_at)
            VALUES (#{roomId}, #{roomName}, #{reporterId}, #{reporterName}, #{description},
                    #{clientRequestId}, #{requestHash}, #{status}, #{version}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WorkOrderRow row);

    @Insert("""
            INSERT INTO work_order_history (work_order_id, action, operator_id, to_status, occurred_at)
            VALUES (#{id}, 'CREATED', #{reporterId}, #{status}, #{createdAt})
            """)
    int insertCreationHistory(WorkOrderRow row);

    @Select("SELECT * FROM work_order WHERE reporter_id = #{reporterId} AND client_request_id = #{key}")
    WorkOrderRow findByRequest(@Param("reporterId") String reporterId, @Param("key") String key);

    @Select("SELECT * FROM work_order WHERE id = #{id}")
    WorkOrderRow findById(long id);

    @Select("SELECT * FROM work_order_history WHERE work_order_id = #{id} ORDER BY occurred_at, id")
    List<HistoryRow> history(long id);

    @Select("<script>SELECT COUNT(*) FROM work_order " + FILTER + "</script>")
    long count(@Param("userId") String userId, @Param("query") WorkOrderQuery query);

    @Select("<script>SELECT * FROM work_order " + FILTER
            + " ORDER BY created_at DESC, id DESC LIMIT #{query.size} OFFSET #{offset}</script>")
    List<WorkOrderRow> list(@Param("userId") String userId, @Param("query") WorkOrderQuery query,
                          @Param("offset") long offset);

    class HistoryRow {
        public long id;
        public long workOrderId;
        public String action;
        public String operatorId;
        public WorkOrderStatus toStatus;
        public LocalDateTime occurredAt;

        WorkOrderHistory toDomain() {
            return new WorkOrderHistory(id, workOrderId, action, operatorId, toStatus,
                    occurredAt.toInstant(ZoneOffset.UTC));
        }
    }
}
