#ifndef UKTUBE_CORE_H
#define UKTUBE_CORE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

int32_t uk_init(const char* state_dir_utf8);
char* uk_classify(const char* text_utf8);
char* uk_classify_with_cat(const char* text_utf8, const char* yt_category_utf8);
int32_t uk_free_seconds_left(void);
int32_t uk_free_seconds_total(void);
int32_t uk_tick_free_time(int32_t seconds);
char* uk_locked_cats_json(void);
char* uk_all_cats_json(void);
int32_t uk_lock_cats_csv(const char* csv_utf8);
int32_t uk_is_setup_done(void);
void uk_mark_setup_done(void);
char* uk_content_rules_json(void);
char* uk_ai_config_json(void);
int32_t uk_ai_has_pass(void);
int32_t uk_ai_verify_or_set_pass(const char* pass_utf8);
int32_t uk_ai_change_pass(const char* old_pass_utf8, const char* new_pass_utf8);
char* uk_ai_next_candidate(int32_t key_count);
void uk_ai_report_status(const char* model_utf8, int32_t key_index, int32_t status_code, int32_t key_count);
void uk_ai_reset_key_cooldowns(void);
void uk_free_string(char* s);

#ifdef __cplusplus
}
#endif

#endif /* UKTUBE_CORE_H */
