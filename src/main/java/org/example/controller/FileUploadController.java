package org.example.controller;

import org.example.config.FileUploadConfig;
import org.example.dto.FileUploadRes;
import org.example.service.VectorIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

@RestController
public class FileUploadController {

    private static final Logger logger = LoggerFactory.getLogger(FileUploadController.class);

    @Autowired
    private FileUploadConfig fileUploadConfig;

    @Autowired
    private VectorIndexService vectorIndexService;

    @PostMapping("/api/upload")
    public ResponseEntity<?> upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) return ResponseEntity.badRequest().body("文件不能为空");

        try {
            // 1. 确保上传目录存在
            Path uploadDir = Paths.get(fileUploadConfig.getPath()).normalize();
            if (!Files.exists(uploadDir)) Files.createDirectories(uploadDir);

            // 2. 保存文件到本地
            String filename = file.getOriginalFilename();
            Path targetPath = uploadDir.resolve(filename).normalize();

            // 覆盖保存
            Files.copy(file.getInputStream(), targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            logger.info("文件已保存: {}", targetPath);

            // 3. 触发 RAG 索引流程
            vectorIndexService.indexSingleFile(targetPath.toString());

            // 4. 【关键修复】构建符合前端要求的响应格式！
            // 前端只认：{ "code": 200, "message": "success", "data": ... }
            Map<String, Object> response = new HashMap<>();
            response.put("code", 200);
            response.put("message", "success");
            response.put("data", new FileUploadRes(filename, targetPath.toString(), file.getSize()));

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("上传/索引失败", e);
            // 失败时也返回规范的 JSON
            Map<String, Object> errorResponse = new HashMap<>();
            errorResponse.put("code", 500);
            errorResponse.put("message", "处理失败: " + e.getMessage());
            return ResponseEntity.internalServerError().body(errorResponse);
        }
    }
}