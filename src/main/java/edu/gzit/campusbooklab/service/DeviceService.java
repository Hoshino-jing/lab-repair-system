package edu.gzit.campusbooklab.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.gzit.campusbooklab.common.BizException;
import edu.gzit.campusbooklab.dto.DeviceReq;
import edu.gzit.campusbooklab.entity.Device;
import edu.gzit.campusbooklab.mapper.DeviceMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 设备台账服务：列表走 Redis 缓存，增删改时清缓存 */
@Service
public class DeviceService {

    @Autowired
    private DeviceMapper deviceMapper;

    public Device getById(Long id) {
        return deviceMapper.selectById(id);
    }

    /** 正常状态设备列表（报修下拉选择用，Redis 缓存 10 分钟） */
    @Cacheable("devices")
    public List<Device> listNormal() {
        return deviceMapper.selectList(Wrappers.<Device>lambdaQuery()
                .eq(Device::getStatus, "NORMAL").orderByAsc(Device::getDeviceCode));
    }

    /** 报修页面下拉选项（设备基础信息缓存） */
    public List<Map<String, Object>> options() {
        return listNormal().stream().map(d -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", d.getId());
            m.put("deviceCode", d.getDeviceCode());
            m.put("deviceName", d.getDeviceName());
            m.put("category", d.getCategory());
            m.put("location", d.getLocation());
            return m;
        }).collect(Collectors.toList());
    }

    /** 管理端列表（含已报废，支持关键字搜索，不缓存保证实时） */
    public List<Device> adminList(String keyword) {
        if (!StringUtils.hasText(keyword)) {
            return deviceMapper.selectList(Wrappers.<Device>lambdaQuery().orderByDesc(Device::getId));
        }
        String kw = keyword.trim();
        return deviceMapper.selectList(Wrappers.<Device>lambdaQuery()
                .like(Device::getDeviceCode, kw)
                .or().like(Device::getDeviceName, kw)
                .or().like(Device::getCategory, kw)
                .or().like(Device::getLocation, kw)
                .orderByDesc(Device::getId));
    }

    @CacheEvict("devices")
    public Device add(DeviceReq req) {
        Device exist = deviceMapper.selectOne(Wrappers.<Device>lambdaQuery()
                .eq(Device::getDeviceCode, req.getDeviceCode()));
        if (exist != null) {
            throw new BizException("设备编号已存在：" + req.getDeviceCode());
        }
        Device d = new Device();
        BeanUtils.copyProperties(req, d);
        if (!StringUtils.hasText(d.getStatus())) {
            d.setStatus("NORMAL");
        }
        deviceMapper.insert(d);
        return d;
    }

    @CacheEvict("devices")
    public Device update(Long id, DeviceReq req) {
        Device d = deviceMapper.selectById(id);
        if (d == null) {
            throw new BizException("设备不存在");
        }
        Device dup = deviceMapper.selectOne(Wrappers.<Device>lambdaQuery()
                .eq(Device::getDeviceCode, req.getDeviceCode()).ne(Device::getId, id));
        if (dup != null) {
            throw new BizException("设备编号已存在：" + req.getDeviceCode());
        }
        BeanUtils.copyProperties(req, d);
        deviceMapper.updateById(d);
        return d;
    }

    @CacheEvict("devices")
    public void delete(Long id) {
        if (deviceMapper.selectById(id) == null) {
            throw new BizException("设备不存在");
        }
        deviceMapper.deleteById(id);
    }
}
