package kz.foodsave.fileservice.config;

import io.minio.BucketExistsArgs;
import io.minio.GetBucketPolicyArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(FileProperties.class)
public class MinioConfig {

    private static final Logger log = LoggerFactory.getLogger(MinioConfig.class);
    private final FileProperties props;

    public MinioConfig(FileProperties props) { this.props = props; }

    @Bean
    public MinioClient minioClient() {
        return buildClient();
    }

    private MinioClient buildClient() {
        MinioClient.Builder builder = MinioClient.builder()
                .endpoint(props.getMinio().getEndpoint())
                .credentials(props.getMinio().getAccessKey(), props.getMinio().getSecretKey());
        // Yandex Object Storage требует region (ru-central1); MinIO local — пусто.
        String region = props.getMinio().getRegion();
        if (region != null && !region.isBlank()) {
            builder.region(region);
        }
        return builder.build();
    }

    @PostConstruct
    public void ensureBuckets() {
        String documents = props.getDocuments().getBucket();
        // Закрытый бакет документов не должен попасть в список публичных: на них
        // в проде выставлен anonymous download, договоры открылись бы по ссылке.
        if (props.getBuckets().stream().anyMatch(b -> b.equalsIgnoreCase(documents))) {
            throw new IllegalStateException("foodsave.files.buckets must not contain the private documents bucket '"
                    + documents + "'");
        }
        if (!props.getMinio().isAutoCreateBuckets()) {
            log.info("Bucket auto-create disabled (Yandex/managed S3) — buckets must pre-exist");
            return;
        }
        MinioClient client = buildClient();
        String prefix = props.getMinio().getBucketPrefix();
        for (String logical : props.getBuckets()) {
            String bucket = prefix + logical;
            try {
                boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
                if (!exists) {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("Created bucket: {}", bucket);
                }
            } catch (Exception e) {
                log.warn("Bucket init failed for {}: {}", bucket, e.getMessage());
            }
        }
        ensurePrivateBucket(client, prefix + documents);
    }

    /**
     * Бакет документов создаётся без политики: в MinIO это значит «только по ключу
     * доступа». Если кто-то вручную повесил на него публичную политику — громко пишем в лог.
     */
    private void ensurePrivateBucket(MinioClient client, String bucket) {
        try {
            if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("Created private bucket: {}", bucket);
            }
            String policy = client.getBucketPolicy(GetBucketPolicyArgs.builder().bucket(bucket).build());
            if (policy != null && !policy.isBlank()) {
                log.error("Private documents bucket {} has a bucket policy — remove it, documents must not be public: {}",
                        bucket, policy);
            }
        } catch (Exception e) {
            log.warn("Private bucket init/check failed for {}: {}", bucket, e.getMessage());
        }
    }
}
