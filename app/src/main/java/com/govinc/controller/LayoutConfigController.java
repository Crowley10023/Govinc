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
@RequestMapping("/config/layout")
public class LayoutConfigController {
    @Autowired
    private LayoutConfigurationRepository layoutConfigurationRepository;

    @GetMapping
    public String getLayoutConfig(Model model) {
        LayoutConfiguration layoutConfig = layoutConfigurationRepository.findAll().stream().findFirst().orElse(new LayoutConfiguration());
        model.addAttribute("layoutConfig", layoutConfig);
        return "layout-config";
    }

    @PostMapping
    public String saveLayoutConfig(
            @ModelAttribute LayoutConfiguration layoutConfig,
            Model model) throws IOException {
        
        System.out.println("=== DEBUG: saveLayoutConfig called ===");
        System.out.println("Incoming layoutConfig ID: " + layoutConfig.getId());
        System.out.println("Incoming primaryColor: " + layoutConfig.getPrimaryColor());
        System.out.println("Incoming primaryColorDark: " + layoutConfig.getPrimaryColorDark());
        
        LayoutConfiguration persisted = layoutConfigurationRepository.findAll().stream().findFirst().orElse(new LayoutConfiguration());

        // Update all color/theme fields from the form
        if (layoutConfig.getPrimaryColor() != null && !layoutConfig.getPrimaryColor().trim().isEmpty()) {
            persisted.setPrimaryColor(layoutConfig.getPrimaryColor());
        }
        if (layoutConfig.getPrimaryColorDark() != null && !layoutConfig.getPrimaryColorDark().trim().isEmpty()) {
            persisted.setPrimaryColorDark(layoutConfig.getPrimaryColorDark());
        }
        if (layoutConfig.getAccentColor() != null && !layoutConfig.getAccentColor().trim().isEmpty()) {
            persisted.setAccentColor(layoutConfig.getAccentColor());
        }
        // Legacy colour fields (@Deprecated in LayoutConfiguration) are no longer part of the form: bound defaults must not
        // overwrite the persisted values, so they are intentionally not copied here.
        if (layoutConfig.getFontFamily() != null && !layoutConfig.getFontFamily().trim().isEmpty()) {
            persisted.setFontFamily(layoutConfig.getFontFamily());
        }
        if (layoutConfig.getFontSizeNav() != null && !layoutConfig.getFontSizeNav().trim().isEmpty()) {
            persisted.setFontSizeNav(layoutConfig.getFontSizeNav());
        }
        if (layoutConfig.getFontSizeHeadline() != null && !layoutConfig.getFontSizeHeadline().trim().isEmpty()) {
            persisted.setFontSizeHeadline(layoutConfig.getFontSizeHeadline());
        }

        if (layoutConfig.getFontSizeBody() != null && !layoutConfig.getFontSizeBody().trim().isEmpty()) {
            persisted.setFontSizeBody(layoutConfig.getFontSizeBody());
        }
        if (layoutConfig.getFontSizeBtn() != null && !layoutConfig.getFontSizeBtn().trim().isEmpty()) {
            persisted.setFontSizeBtn(layoutConfig.getFontSizeBtn());
        }
        if (layoutConfig.getSpacingBase() != null && !layoutConfig.getSpacingBase().trim().isEmpty()) {
            persisted.setSpacingBase(layoutConfig.getSpacingBase());
        }

        try {
            layoutConfigurationRepository.save(persisted);
            System.out.println("Successfully saved layoutConfig with primaryColor: " + persisted.getPrimaryColor());
        } catch (Exception e) {
            System.err.println("Error saving layoutConfig: " + e.getMessage());
            e.printStackTrace();
            throw e;
        }
        
        // Ensure the model has a properly initialized layoutConfig
        LayoutConfiguration finalConfig = layoutConfigurationRepository.findAll().stream().findFirst().orElse(new LayoutConfiguration());
        model.addAttribute("layoutConfig", finalConfig);
        model.addAttribute("saved", true);
        return "layout-config";
    }


}