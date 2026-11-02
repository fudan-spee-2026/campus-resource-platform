package edu.fudan.campus.classroom.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

/** Server-owned timestamps, independent of the database host timezone. */
@Component
public class IdentityTimestampHandler implements MetaObjectHandler {
    private final Clock clock;

    public IdentityTimestampHandler(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now(clock);
        setIfPresent(metaObject, "createdAt", now);
        setIfPresent(metaObject, "updatedAt", now);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        setIfPresent(metaObject, "updatedAt", LocalDateTime.now(clock));
    }

    private void setIfPresent(MetaObject metaObject, String field, LocalDateTime value) {
        if (metaObject.hasSetter(field)) {
            setFieldValByName(field, value, metaObject);
        }
    }
}
