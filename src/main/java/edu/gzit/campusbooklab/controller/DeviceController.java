package edu.gzit.campusbooklab.controller;

import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.service.DeviceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 设备下拉选项：报修页面选择台账设备 / 工程师查看分类 */
@RestController
public class DeviceController {

    @Autowired
    private DeviceService deviceService;

    @GetMapping("/api/devices/options")
    public ApiResult<List<Map<String, Object>>> options() {
        return ApiResult.ok(deviceService.options());
    }
}
