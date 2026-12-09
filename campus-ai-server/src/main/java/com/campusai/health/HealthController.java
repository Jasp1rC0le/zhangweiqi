package com.campusai.health;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/health")
public class  HealthController {
    private final JdbcTemplate jdbc;
    private final boolean teachingEnabled;
    private final boolean identitiesEnabled;
    private final boolean rostersEnabled;
    private final boolean lifecycleEnabled;
    @Value("${app.teaching.responsibility-enabled:false}") private boolean responsibilityEnabled;
    @Value("${app.teaching.lesson-change-enabled:false}") private boolean lessonChangesEnabled;
    @Value("${app.teaching.night-roll-call.boundary:}") private String nightRollCallBoundary = "";

    public HealthController(JdbcTemplate jdbc) {
        this(jdbc,false);
    }
    public HealthController(JdbcTemplate jdbc,boolean teachingEnabled) { this(jdbc,teachingEnabled,false); }
    public HealthController(JdbcTemplate jdbc,@Value("${app.teaching.enabled:false}") boolean teachingEnabled,
            @Value("${app.teaching.identity-enabled:false}") boolean identitiesEnabled) {
        this(jdbc,teachingEnabled,identitiesEnabled,false);
    }
    public HealthController(JdbcTemplate jdbc,boolean teachingEnabled,boolean identitiesEnabled,boolean rostersEnabled){this(jdbc,teachingEnabled,identitiesEnabled,rostersEnabled,false);}
    @Autowired public HealthController(JdbcTemplate jdbc,@Value("${app.teaching.enabled:false}") boolean teachingEnabled,
            @Value("${app.teaching.identity-enabled:false}") boolean identitiesEnabled,@Value("${app.teaching.roster-enabled:false}") boolean rostersEnabled,
            @Value("${app.teaching.lifecycle-enabled:false}") boolean lifecycleEnabled) {
        this.jdbc=jdbc;this.teachingEnabled=teachingEnabled;
        this.identitiesEnabled=identitiesEnabled;
        this.rostersEnabled=rostersEnabled;
        this.lifecycleEnabled=lifecycleEnabled;
    }

    @GetMapping
    public HealthResponse health() {
        return new HealthResponse("UP", "campus-ai-server", Instant.now());
    }

    /** Readiness checks the configured database and tables needed by core requests. */
    @GetMapping("/ready")
    public ResponseEntity<ReadyResponse> ready() {
        try {
            Integer tables = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                    AND table_name IN ('users', 'auth_sessions', 'ai_conversations', 'ai_chat_request_receipts',
                                       'knowledge_documents', 'ai_daily_token_quota', 'user_privacy_consents',
                                       'student_projects', 'student_project_versions',
                                       'project_reviews', 'ai_token_reservations', 'account_emails',
                                       'account_action_tokens', 'account_username_changes', 'password_reset_dispatch', 'auth_login_attempts', 'user_profiles',
                                       'campus_wall_entries', 'campus_wall_likes', 'campus_wall_reports',
                                       'campus_merchant_ratings', 'campus_merchant_reviews',
                                       'campus_review_likes', 'contact_messages', 'schools', 'background_jobs',
                                       'ai_messages', 'ai_model_usage', 'ai_daily_quota', 'knowledge_update_candidates',
                                       'campus_employers', 'campus_employer_candidates', 'campus_jobs', 'campus_canteens',
                                       'campus_canteen_merchants', 'campus_merchant_photos', 'knowledge_chunks',
                                       'knowledge_eval_cases', 'knowledge_document_events', 'knowledge_maintenance_events', 'knowledge_chunk_embeddings',
                                       'knowledge_document_versions', 'ai_message_citations', 'ai_message_feedback',
                                       'ai_feedback_resolutions', 'knowledge_submissions',
                                       'ai_spend_buckets', 'ai_provider_attempts', 'contact_submission_keys',
                                       'student_timetable_versions', 'student_timetables',
                                       'student_course_schedule_versions', 'student_course_schedules',
                                       'material_command_receipts', 'private_material_files', 'private_material_quota', 'private_material_deletions',
                                       'personal_schedule_terms', 'personal_schedule_history')
                    AND EXISTS (SELECT 1 FROM information_schema.columns
                                WHERE table_schema = DATABASE() AND table_name = 'ai_messages'
                                AND column_name = 'web_sources_json')
                    """, Integer.class);
            if (tables != null && tables == 59) {
                if(lessonChangesEnabled){
                    if(!teachingEnabled||!identitiesEnabled||!rostersEnabled||!lifecycleEnabled)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                    Integer changes=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('teaching_schedule_locks','teaching_lesson_changes')",Integer.class);
                    if(changes==null||changes!=2)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                }
                if(responsibilityEnabled){
                    if(!teachingEnabled||!identitiesEnabled)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                    Integer scopes=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('teaching_grant_versions','teaching_grant_audit')",Integer.class);
                    if(scopes==null||scopes!=2)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                }
                if(teachingEnabled) {
                    Integer teaching=jdbc.queryForObject("""
                            SELECT COUNT(*) FROM information_schema.tables
                            WHERE table_schema = DATABASE()
                            AND engine = 'InnoDB'
                            AND table_name IN ('teaching_classes','teaching_students','teaching_grants',
                              'teaching_binding_audit','teaching_courses','teaching_lessons',
                              'teaching_attendance','teaching_attendance_audit','teaching_notices',
                              'teaching_check_in_browser_keys','teaching_check_in_devices','teaching_check_in_rounds',
                              'teaching_check_in_attempts','teaching_check_in_round_results','teaching_check_in_round_participants',
                              'teaching_check_in_active_devices','teaching_check_in_device_reviews',
                              'teaching_check_in_review_browser_locks','teaching_device_review_receipts',
                              'teaching_bulk_attendance_receipts','teaching_bulk_attendance_undo')
                            AND (SELECT COUNT(*) FROM information_schema.columns
                                 WHERE table_schema=DATABASE() AND (table_name,column_name) IN (
                                   ('teaching_attendance','current_check_in_audit_id'),
                                   ('teaching_check_in_round_results','location_required'),
                                   ('teaching_check_in_active_devices','verified_user_id')
                                 )) = 3
                            AND (SELECT COUNT(DISTINCT table_name,key_columns) FROM (
                                SELECT table_name,GROUP_CONCAT(column_name ORDER BY column_name) AS key_columns
                                FROM information_schema.statistics
                                WHERE table_schema=DATABASE() AND non_unique=0 AND table_name IN (
                                  'teaching_check_in_browser_keys','teaching_check_in_devices','teaching_check_in_rounds',
                                  'teaching_check_in_attempts','teaching_check_in_round_results','teaching_check_in_round_participants',
                                  'teaching_check_in_active_devices','teaching_check_in_device_reviews',
                                  'teaching_check_in_review_browser_locks','teaching_device_review_receipts',
                                  'teaching_bulk_attendance_receipts','teaching_bulk_attendance_undo')
                                GROUP BY table_name,index_name
                                HAVING COUNT(column_name)=COUNT(*) AND COUNT(sub_part)=0
                            ) AS unique_keys WHERE (table_name,key_columns) IN (
                                ('teaching_check_in_browser_keys','browser_id'),
                                ('teaching_check_in_browser_keys','key_digest'),
                                ('teaching_check_in_devices','device_digest'),
                                ('teaching_check_in_devices','device_digest,school_id'),
                                ('teaching_check_in_rounds','lesson_id'),
                                ('teaching_check_in_rounds','round_id'),
                                ('teaching_check_in_attempts','round_id,student_id'),
                                ('teaching_check_in_round_results','round_id'),
                                ('teaching_check_in_round_participants','round_id,student_id'),
                                ('teaching_check_in_active_devices','school_id,student_id'),
                                ('teaching_check_in_active_devices','device_digest,school_id'),
                                ('teaching_check_in_device_reviews','round_id,student_id'),
                                ('teaching_check_in_device_reviews','device_digest,round_id'),
                                ('teaching_check_in_device_reviews','request_id'),
                                ('teaching_check_in_review_browser_locks','device_digest'),
                                ('teaching_device_review_receipts','request_id'),
                                ('teaching_bulk_attendance_receipts','actor_id,lesson_id,request_id'),
                                ('teaching_bulk_attendance_undo','actor_id,lesson_id,request_id')
                            )) = 18
                            """,Integer.class);
                    if (teaching == null || teaching != 21 || !nightCheckInReady()) {
                        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                    }
                }
                if(identitiesEnabled) {
                    Integer identities=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('teaching_identities','teaching_identity_audit')",Integer.class);
                    if(identities==null || identities!=2) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                }
                if(rostersEnabled) {
                    if(!teachingEnabled) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                    Integer rosters=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('teaching_course_rosters','teaching_course_members','teaching_attendance_scopes','teaching_enrollment_audit')",Integer.class);
                    if(rosters==null || rosters!=4) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                }
                if(lifecycleEnabled){
                    if(!teachingEnabled || !rostersEnabled)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                    Integer lifecycle=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('teaching_student_lifecycle','teaching_course_enrollment_modes','teaching_student_transition_audit','teaching_future_scope_audit','teaching_enrollment_requests','teaching_course_mode_reviews')",Integer.class);
                    if(lifecycle==null || lifecycle!=6)return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ReadyResponse("NOT_READY"));
                }
                return ResponseEntity.ok(new ReadyResponse("READY"));
            }
        } catch (DataAccessException exception) {
            // Do not disclose JDBC URLs, credentials, or schema details publicly.
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ReadyResponse("NOT_READY"));
    }

    private boolean nightCheckInReady() {
        if (nightRollCallBoundary.isBlank()) return true;
        Integer tables = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema=DATABASE() AND engine='InnoDB'
                  AND table_name IN ('teaching_night_roll_call_rounds','teaching_night_roll_call_members',
                                     'teaching_night_roll_call_device_reviews')
                  AND (SELECT COUNT(DISTINCT table_name,key_columns) FROM (
                      SELECT table_name,GROUP_CONCAT(column_name ORDER BY column_name) AS key_columns
                      FROM information_schema.statistics
                      WHERE table_schema=DATABASE() AND non_unique=0 AND table_name IN (
                          'teaching_night_roll_call_rounds','teaching_night_roll_call_members',
                          'teaching_night_roll_call_device_reviews')
                      GROUP BY table_name,index_name
                      HAVING COUNT(column_name)=COUNT(*) AND COUNT(sub_part)=0
                  ) AS unique_keys WHERE (table_name,key_columns) IN (
                      ('teaching_night_roll_call_rounds','id'),
                      ('teaching_night_roll_call_rounds','class_id,night_date,school_id'),
                      ('teaching_night_roll_call_members','round_id,student_id'),
                      ('teaching_night_roll_call_device_reviews','round_id,student_id'),
                      ('teaching_night_roll_call_device_reviews','device_digest,round_id'),
                      ('teaching_night_roll_call_device_reviews','review_code,round_id'),
                      ('teaching_night_roll_call_device_reviews','request_id')
                  ))=7
                """, Integer.class);
        return tables != null && tables == 3;
    }

    public record HealthResponse(String status, String service, Instant timestamp) {
    }

    public record ReadyResponse(String status) {
    }
}
