package com.govinc.controller;

import com.govinc.entity.LayoutConfiguration;
import com.govinc.entity.LayoutConfigurationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;

@Controller
@RequestMapping("/config/image-upload")
public class ImageUploadController {
    
    @Autowired
    private LayoutConfigurationRepository layoutConfigurationRepository;

    @GetMapping
    public String showImageUploadPage(Model model) {
        LayoutConfiguration layoutConfig = layoutConfigurationRepository.findAll().stream()
                .findFirst().orElse(new LayoutConfiguration());
        model.addAttribute("layoutConfig", layoutConfig);
        model.addAttribute("hasImage", layoutConfig.getImageData() != null);
        return "image-upload";
    }

    @PostMapping
    public String uploadImage(
            @RequestParam("imageFile") MultipartFile imageFile,
            Model model) throws IOException {
        
        System.out.println("=== DEBUG: Image upload called ===");
        System.out.println("File name: " + (imageFile != null ? imageFile.getOriginalFilename() : "null"));
        System.out.println("File size: " + (imageFile != null ? imageFile.getSize() : 0));
        
        if (imageFile == null || imageFile.isEmpty()) {
            model.addAttribute("error", "Please select an image file to upload.");
            model.addAttribute("errorKey", "imageUpload.msg.noFile");
            return showImageUploadPage(model);
        }

        // Validate file type
        String contentType = imageFile.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            model.addAttribute("error", "Please select a valid image file (PNG, JPG, GIF, etc.).");
            model.addAttribute("errorKey", "imageUpload.msg.invalidType");
            return showImageUploadPage(model);
        }

        // Validate file size (e.g., max 5MB)
        if (imageFile.getSize() > 5 * 1024 * 1024) {
            model.addAttribute("error", "Image file size must be less than 5MB.");
            model.addAttribute("errorKey", "imageUpload.msg.tooLarge");
            return showImageUploadPage(model);
        }

        try {
            // Get all configs (cleanup duplicates!)
            java.util.List<LayoutConfiguration> configs = layoutConfigurationRepository.findAll();
            LayoutConfiguration layoutConfig;
            if (configs.isEmpty()) {
                layoutConfig = new LayoutConfiguration();
            } else {
                layoutConfig = configs.get(0);
                // Remove extras if any
                if (configs.size() > 1) {
                    for (int i = 1; i < configs.size(); i++) {
                        layoutConfigurationRepository.delete(configs.get(i));
                    }
                }
            }
            // Update image data
            layoutConfig.setImageData(imageFile.getBytes());
            layoutConfig.setImageType(contentType);
            // Save to database (only one config remains)
            layoutConfigurationRepository.save(layoutConfig);
            System.out.println("Image uploaded successfully: " + imageFile.getOriginalFilename());
            // Refresh the model
            model.addAttribute("layoutConfig", layoutConfig);
            model.addAttribute("hasImage", true);
            model.addAttribute("success", "Image uploaded successfully!");
            model.addAttribute("successKey", "imageUpload.msg.uploaded");
            
        } catch (Exception e) {
            System.err.println("Error uploading image: " + e.getMessage());
            e.printStackTrace();
            model.addAttribute("error", "Failed to upload image. Please try again.");
            model.addAttribute("errorKey", "imageUpload.msg.uploadFailed");
        }
        
        return "image-upload";
    }

    @PostMapping("/delete")
    public String deleteImage(Model model) {
        try {
            LayoutConfiguration layoutConfig = layoutConfigurationRepository.findAll().stream()
                    .findFirst().orElse(new LayoutConfiguration());
            
            layoutConfig.setImageData(null);
            layoutConfig.setImageType(null);
            
            layoutConfigurationRepository.save(layoutConfig);
            
            model.addAttribute("layoutConfig", layoutConfig);
            model.addAttribute("hasImage", false);
            model.addAttribute("success", "Image deleted successfully!");
            model.addAttribute("successKey", "imageUpload.msg.deleted");
            
        } catch (Exception e) {
            System.err.println("Error deleting image: " + e.getMessage());
            model.addAttribute("error", "Failed to delete image. Please try again.");
            model.addAttribute("errorKey", "imageUpload.msg.deleteFailed");
        }
        
        return "image-upload";
    }

    /**
     * Serves the configured logo. This endpoint is also used anonymously (login page, assessment-direct pages),
     * see PUBLIC_URLS in SecurityConfig. The page templates show the logo as soon as the layout row has
     * non-empty image data ("hasLogo"), so the same condition applies here: the content type is only a
     * hint and is derived from the data (or defaults to PNG) when it is missing or not a valid media type.
     */
    @GetMapping("/preview")
    @ResponseBody
    public ResponseEntity<byte[]> getImagePreview() {
        LayoutConfiguration config = layoutConfigurationRepository.findAll().stream()
                .filter(c -> c.getImageData() != null && c.getImageData().length > 0)
                .findFirst().orElse(null);

        if (config == null) {
            return ResponseEntity.notFound().build();
        }

        byte[] data = config.getImageData();
        return ResponseEntity.ok()
                .contentType(resolveImageType(config.getImageType(), data))
                .body(data);
    }

    private static MediaType resolveImageType(String storedType, byte[] data) {
        if (storedType != null && !storedType.isBlank()) {
            try {
                return MediaType.parseMediaType(storedType.trim());
            } catch (RuntimeException ignored) {
                // fall through to sniffing
            }
        }
        if (data.length > 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return MediaType.IMAGE_JPEG;
        }
        if (data.length > 3 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F') {
            return MediaType.IMAGE_GIF;
        }
        String head = new String(data, 0, Math.min(data.length, 256), java.nio.charset.StandardCharsets.ISO_8859_1);
        if (head.contains("<svg") || head.contains("<?xml")) {
            return MediaType.parseMediaType("image/svg+xml");
        }
        return MediaType.IMAGE_PNG;
    }
}