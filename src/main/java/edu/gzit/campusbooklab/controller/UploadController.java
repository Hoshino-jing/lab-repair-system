package edu.gzit.campusbooklab.controller;

import edu.gzit.campusbooklab.common.ApiResult;
import edu.gzit.campusbooklab.service.UploadService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.Map;

/** 图片上传：故障照片 / 检修凭证 */
@RestController
public class UploadController {

    @Autowired
    private UploadService uploadService;

    @PostMapping("/api/upload")
    public ApiResult<Map<String, String>> upload(@RequestParam("file") MultipartFile file) {
        String url = uploadService.save(file);
        Map<String, String> m = new HashMap<>();
        m.put("url", url);
        return ApiResult.ok(m);
    }
}
