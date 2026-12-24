package com.threadly.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Data
public class UpdateProfileRequest {
    @Size(min = 3, max = 20)
    private String username;
    private String bio;
    private MultipartFile image;
}
