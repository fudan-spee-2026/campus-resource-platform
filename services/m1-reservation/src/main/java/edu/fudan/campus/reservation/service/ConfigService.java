package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Service;

import java.util.List;

/** 系统参数读取/调整（表 system_config）。 */

@Service
public class ConfigService {

    private final SystemConfigMapper configMapper;

    public ConfigService(SystemConfigMapper configMapper) {
        this.configMapper = configMapper;
    }

    public int getInt(String key, int defaultValue) {
        SystemConfig config = configMapper.selectById(key);
        if (config == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(config.getConfigValue().trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public List<SystemConfig> listAll() {
        return configMapper.selectList(null);
    }

    /** 更新参数值（管理员接口调用）。TODO(C07)：接入 JWT 后校验 room:manage 等权限。 */
    public SystemConfig update(String key, String value) {
        SystemConfig config = configMapper.selectById(key);
        if (config == null) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "未知参数：" + key);
        }
        try {
            Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "参数值须为整数：" + value);
        }
        config.setConfigValue(value.trim());
        configMapper.updateById(config);
        return configMapper.selectById(key); // 回读 ON UPDATE 刷新的 updatedAt
    }
}
