ALTER TABLE `user`
    ADD COLUMN IF NOT EXISTS preferred_language VARCHAR(10) NULL;
ALTER TABLE general_config
    ADD COLUMN IF NOT EXISTS default_language VARCHAR(10) NULL;
