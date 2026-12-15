package kz.foodsave.fileservice.domain;

import java.util.Arrays;

public enum Bucket {
    PARTNER_IMAGES("partner-images"),
    BOX_IMAGES("box-images"),
    USER_AVATARS("user-avatars"),
    AD_BANNERS("ad-banners"),
    SUPPORT("support"),
    REVIEWS("reviews"),
    UGC_VIDEOS("ugc-videos");

    private final String value;
    Bucket(String value) { this.value = value; }
    public String value() { return value; }

    public static Bucket fromValue(String v) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Bucket name is required");
        }
        String normalized = v.trim().toLowerCase();
        if ("avatars".equals(normalized) || "avatar".equals(normalized) || "user-avatar".equals(normalized)) return USER_AVATARS;
        if ("box".equals(normalized) || "box-image".equals(normalized) || "boxes".equals(normalized)) return BOX_IMAGES;
        if ("partner".equals(normalized) || "partner-image".equals(normalized) || "partners".equals(normalized)) return PARTNER_IMAGES;
        if ("banner".equals(normalized) || "banners".equals(normalized) || "ad-banner".equals(normalized)) return AD_BANNERS;
        if ("support".equals(normalized) || "support-attachments".equals(normalized) || "support-images".equals(normalized) || "ticket".equals(normalized) || "tickets".equals(normalized)) return SUPPORT;
        if ("review".equals(normalized) || "reviews".equals(normalized) || "review-images".equals(normalized)) return REVIEWS;
        if ("ugc".equals(normalized) || "ugc-video".equals(normalized) || "ugc-videos".equals(normalized)
                || "find-video".equals(normalized)) return UGC_VIDEOS;
        return Arrays.stream(values()).filter(b -> b.value.equalsIgnoreCase(normalized)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown bucket: " + v));
    }
}
