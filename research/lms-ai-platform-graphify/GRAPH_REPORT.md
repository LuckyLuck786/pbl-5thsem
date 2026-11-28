# Graph Report - lms  (2026-11-21)

## Corpus Check
- 236 files · ~143,609 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 12 file(s) not represented in the graph (top: (none) 6, .example 2, .ini 1)

## Summary
- 1717 nodes · 4403 edges · 95 communities (78 shown, 17 thin omitted)
- Extraction: 99% EXTRACTED · 1% INFERRED · 0% AMBIGUOUS · INFERRED: 51 edges (avg confidence: 0.86)
- Token cost: 0 input · 0 output

## Community Hubs (Navigation)
- Community 0
- Community 1
- Community 2
- Community 3
- Community 4
- Community 5
- Community 6
- Community 7
- Community 8
- Community 9
- Community 10
- Community 11
- Community 12
- Community 13
- Community 14
- Community 15
- Community 16
- Community 17
- Community 18
- Community 19
- Community 20
- Community 21
- Community 22
- Community 23
- Community 24
- Community 25
- Community 26
- Community 27
- Community 28
- Community 29
- Community 30
- Community 31
- Community 32
- Community 33
- Community 34
- Community 35
- Community 36
- Community 37
- Community 38
- Community 39
- Community 40
- Community 41
- Community 42
- Community 43
- Community 44
- Community 45
- Community 46
- Community 47
- Community 48
- Community 49
- Community 50
- Community 51
- Community 52
- Community 53
- Community 54
- Community 55
- Community 56
- Community 57
- Community 58
- Community 59
- Community 60
- Community 61
- Community 62
- Community 63
- Community 64
- Community 65
- Community 66
- Community 67
- Community 68
- Community 69
- Community 70
- Community 71
- Community 72
- Community 73
- Community 74
- Community 75
- Community 76
- Community 77
- Community 78
- Community 79
- Community 80
- Community 81
- Community 82
- Community 84
- Community 85
- Community 87
- Community 88

## God Nodes (most connected - your core abstractions)
1. `useI18n()` - 65 edges
2. `apiErrorMessage()` - 61 edges
3. `query()` - 54 edges
4. `Alert()` - 53 edges
5. `notFound()` - 52 edges
6. `queryOne()` - 47 edges
7. `Card()` - 44 edges
8. `get_settings()` - 32 edges
9. `forbidden()` - 32 edges
10. `react` - 32 edges

## Surprising Connections (you probably didn't know these)
- `send_message()` --uses--> `LLMError`  [INFERRED]
  ai-service/app/routers/chat.py → ai-service/app/core/llm.py
- `explain()` --uses--> `LLMError`  [INFERRED]
  ai-service/app/routers/explain.py → ai-service/app/core/llm.py
- `generate_flashcards()` --uses--> `LLMError`  [INFERRED]
  ai-service/app/routers/flashcards.py → ai-service/app/core/llm.py
- `generate_quiz()` --uses--> `LLMError`  [INFERRED]
  ai-service/app/routers/quiz_gen.py → ai-service/app/core/llm.py
- `test_recompute_endpoint_returns_the_batch_summary()` --indirect_call--> `recommendations()`  [INFERRED]
  ai-service/tests/test_recommendations_job.py → ai-service/app/routers/recommendations.py

## Import Cycles
- 2-file cycle: `backend/src/modules/account/account.service.ts -> backend/src/modules/auth/auth.service.ts -> backend/src/modules/account/account.service.ts`

## Communities (95 total, 17 thin omitted)

### Community 0 - "Community 0"
Cohesion: 0.06
Nodes (48): createApp(), authenticate(), Express, Request, optionalAuthenticate(), errorHandler(), notFoundHandler(), requestLogger() (+40 more)

### Community 1 - "Community 1"
Cohesion: 0.10
Nodes (55): migrate(), withTransaction(), accountRouter, deleteSchema, emailChangeSchema, forgotSchema, googleSchema, password (+47 more)

### Community 2 - "Community 2"
Cohesion: 0.08
Nodes (46): queryOne(), cacheDel(), AuthUser, requireRole(), announcementSchema, announcementsRouter, requireOwnedCourse(), upload (+38 more)

### Community 3 - "Community 3"
Cohesion: 0.06
Nodes (26): build_context_blocks(), build_system_prompt(), fallback_reply(), relevant(), retrieve(), create_session(), CreateSessionRequest, list_messages() (+18 more)

### Community 4 - "Community 4"
Cohesion: 0.05
Nodes (47): dependencies, hls.js@^1.7.3, react@^18.3.1, react-dom@^18.3.1, react-redux@^9.1.2, react-router-dom@^6.28.0, @reduxjs/toolkit@^2.3.0, @tanstack/react-query@^5.59.20 (+39 more)

### Community 5 - "Community 5"
Cohesion: 0.08
Nodes (18): _find_env_file(), db_cursor(), execute(), query_all(), query_one(), fetch_course_mastery(), quiz_difficulty(), _fallback_cards() (+10 more)

### Community 6 - "Community 6"
Cohesion: 0.15
Nodes (42): ExplainMistake(), Alert(), Card(), Spinner(), AtRiskLearner, AtRiskLearners(), LiveClasses(), LiveSession (+34 more)

### Community 7 - "Community 7"
Cohesion: 0.10
Nodes (40): AiTools(), DEPTH_COLOR, MasteryRow, Props, Tab, AiTutorPanel(), ChatMessage, ChatSource (+32 more)

### Community 8 - "Community 8"
Cohesion: 0.13
Nodes (26): DemoBanner(), GoogleIdApi, GoogleSignIn(), loadGis(), Window, Bell(), Moon(), Sun() (+18 more)

### Community 9 - "Community 9"
Cohesion: 0.09
Nodes (29): query(), main(), upsertCourse(), upsertEnrollment(), upsertLecture(), upsertModule(), upsertUser(), adminRouter (+21 more)

### Community 10 - "Community 10"
Cohesion: 0.06
Nodes (41): cancel-in-progress, group, env, REGION, REGISTRY, target, jobs, production (+33 more)

### Community 11 - "Community 11"
Cohesion: 0.10
Nodes (17): get_settings(), _call_anthropic(), _call_gemini(), _call_groq(), complete(), _gemini_candidate_text(), _gemini_generation_config(), get_provider() (+9 more)

### Community 12 - "Community 12"
Cohesion: 0.08
Nodes (10): download_to_temp(), extract_audio(), ffmpeg_available(), plan_payload(), transcribe(), TranscribeRequest, harness(), test_ffmpeg_available_is_boolean() (+2 more)

### Community 13 - "Community 13"
Cohesion: 0.10
Nodes (23): env, port, cacheGet(), redis, aiChatRateLimiter, authRateLimiter, generalRateLimiter, isProfileRead() (+15 more)

### Community 14 - "Community 14"
Cohesion: 0.12
Nodes (32): cacheSet(), hasRole(), ApproveCourseInput, approveCourseSchema, CatalogQuery, catalogQuerySchema, CreateCourseInput, createCourseSchema (+24 more)

### Community 15 - "Community 15"
Cohesion: 0.08
Nodes (34): description, devDependencies, eslint@^9.39.5, supertest@^7.0.0, @types/bcryptjs@^2.4.6, @types/cors@^2.8.17, @types/express@^4.17.21, @types/jsonwebtoken@^9.0.7 (+26 more)

### Community 16 - "Community 16"
Cohesion: 0.06
Nodes (32): dependencies, bcryptjs@^2.4.3, bullmq@^6.3.11, cors@^2.8.5, dotenv@^16.4.5, express@^4.21.2, express-rate-limit@^7.4.1, google-auth-library@^11.3.1 (+24 more)

### Community 17 - "Community 17"
Cohesion: 0.09
Nodes (20): SESSIONS_FILE, devDependencies, @axe-core/playwright@^4.14.0, @playwright/test@^1.48.0, name, private, scripts, test (+12 more)

### Community 18 - "Community 18"
Cohesion: 0.10
Nodes (10): build_gemini_prompt(), resolve_provider(), _embed_fallback(), _embed_gemini(), pad_to(), _supports_output_dimensionality(), test_output_dimensionality_only_for_mrl_models(), TestEmbeddingPadding (+2 more)

### Community 19 - "Community 19"
Cohesion: 0.10
Nodes (27): Flag(), Trash(), CourseForum(), Props, CatalogPage, Props, DemoState, AdminOverview (+19 more)

### Community 20 - "Community 20"
Cohesion: 0.15
Nodes (23): GraduationCap(), Play(), Star(), StarFilled(), Props, RatingInput(), RatingStars(), Skeleton() (+15 more)

### Community 21 - "Community 21"
Cohesion: 0.10
Nodes (16): generateQuizDraft(), nextId(), allLectures(), courseListItem(), Ctx, enrolLearner(), enrolmentCount(), findLecture() (+8 more)

### Community 22 - "Community 22"
Cohesion: 0.11
Nodes (7): health(), request_id_and_log(), require_internal_token(), root(), call(), _json(), login()

### Community 23 - "Community 23"
Cohesion: 0.11
Nodes (10): embed(), build_recommendations(), _clamp(), _cosine(), recompute_all(), recommendations(), recompute(), test_recompute_all_isolates_a_failing_learner() (+2 more)

### Community 24 - "Community 24"
Cohesion: 0.11
Nodes (19): queueEmail(), ACTIONABLE_EVENTS, confirmPayment(), CourseRow, gatewayError(), handleWebhook(), orderSchema, paymentsRouter (+11 more)

### Community 25 - "Community 25"
Cohesion: 0.10
Nodes (24): AssignmentRecord, AttemptRecord, BookmarkRecord, CertificateRecord, ChatMessageRecord, ChatSessionRecord, CLIPS, CourseRatingRecord (+16 more)

### Community 26 - "Community 26"
Cohesion: 0.14
Nodes (20): nodemailer@^10.0.13, EmailJob, ACCENTS, buildCtaUrl(), buildTransportOptions(), EmailCta, EmailKind, EmailMessage (+12 more)

### Community 27 - "Community 27"
Cohesion: 0.14
Nodes (22): pdf-lib@^1.17.1, qrcode@^1.5.4, buildCertificatePdf(), CertificateData, certificateSerial(), diamond(), drawCentered(), drawOrnamentalRule() (+14 more)

### Community 28 - "Community 28"
Cohesion: 0.14
Nodes (6): average_mastery(), mastery_guidance(), resolve_depth(), TestAverageMastery, TestMasteryGuidance, TestResolveDepth

### Community 29 - "Community 29"
Cohesion: 0.14
Nodes (5): chunk_transcript(), ingest_lecture(), ingest(), IngestRequest, TestChunking

### Community 30 - "Community 30"
Cohesion: 0.10
Nodes (5): client(), secured(), TestTokenEnforced, TestTokenOptionalLocally, unsecured()

### Community 31 - "Community 31"
Cohesion: 0.15
Nodes (11): pool, closeQueues(), setGoogleVerifierForTests(), app, server, shutdown(), { app, api, login, PASSWORD, latestVerificationToken }, { app, api, login, PASSWORD, latestVerificationToken } (+3 more)

### Community 32 - "Community 32"
Cohesion: 0.17
Nodes (19): averageMastery(), ChatSource, Chunk, chunksOf(), Depth, firstSentences(), lectureSummary(), MasteryRow (+11 more)

### Community 33 - "Community 33"
Cohesion: 0.11
Nodes (18): compilerOptions, declaration, esModuleInterop, forceConsistentCasingInFileNames, lib, module, moduleResolution, noImplicitOverride (+10 more)

### Community 34 - "Community 34"
Cohesion: 0.15
Nodes (16): CourseDeck, Rating, RATINGS, StudyCard, en, es, hi, I18nContext (+8 more)

### Community 35 - "Community 35"
Cohesion: 0.11
Nodes (18): compilerOptions, allowImportingTsExtensions, isolatedModules, jsx, lib, module, moduleResolution, noEmit (+10 more)

### Community 36 - "Community 36"
Cohesion: 0.14
Nodes (19): name, runs-on, steps, steps, steps, name, runs-on, steps (+11 more)

### Community 37 - "Community 37"
Cohesion: 0.11
Nodes (17): fromService, generateValue, key, sync, value, envVarKey, name, type (+9 more)

### Community 38 - "Community 38"
Cohesion: 0.26
Nodes (16): addDeduped(), getCertificateQueue(), getIngestionQueue(), getMasteryQueue(), getNotificationQueue(), getRecommendationQueue(), getStreakQueue(), getTranscriptionQueue() (+8 more)

### Community 39 - "Community 39"
Cohesion: 0.22
Nodes (14): registerRecommendationCron(), registerStreakCron(), main(), startWorkers(), absoluteMediaUrl(), forward(), internalHeaders(), randomRequestId() (+6 more)

### Community 40 - "Community 40"
Cohesion: 0.25
Nodes (13): Download(), Medal(), ShieldCheck(), ProgressBar(), formatIssued(), Meta(), VerifiedCertificate, VerifyCertificate() (+5 more)

### Community 41 - "Community 41"
Cohesion: 0.20
Nodes (9): HLS_MANIFEST, hlsUrlFor(), lecturesNeedingVideo(), processLectureVideo(), stageSource(), storage(), transcoder(), VIDEO_ONLY_CONFIG (+1 more)

### Community 42 - "Community 42"
Cohesion: 0.23
Nodes (9): authRouter, LoginInput, loginSchema, logoutSchema, refreshSchema, RegisterInput, registerSchema, getMe() (+1 more)

### Community 43 - "Community 43"
Cohesion: 0.37
Nodes (9): evaluateAllStreaks(), getStreak(), touchStreak(), addDays(), applyActivity(), evaluateStreak(), isoDate(), qualifiesForSevenDayStreak() (+1 more)

### Community 44 - "Community 44"
Cohesion: 0.24
Nodes (12): certificatePdf(), currentUser(), demoAdapter(), findCourse(), HttpError, jsonHeaders(), match(), requireCourseAccess() (+4 more)

### Community 45 - "Community 45"
Cohesion: 0.17
Nodes (12): build, container_name, env_file, ports, profiles, restart, VITE_API_BASE_URL, build (+4 more)

### Community 48 - "Community 48"
Cohesion: 0.18
Nodes (11): scripts, build, dev, lint, migrate, seed, start, test (+3 more)

### Community 49 - "Community 49"
Cohesion: 0.24
Nodes (9): AnswerForGrading, gradeAttempt(), GradeResult, QuestionForGrading, QuestionType, sameSet(), mcq, multi (+1 more)

### Community 50 - "Community 50"
Cohesion: 0.31
Nodes (9): computeMasteryScore(), MASTERY_COMPLETION_WEIGHT, MASTERY_QUIZ_WEIGHT, ModuleMastery, ModuleMasteryInput, recomputeTopicMastery(), recomputeTopicMasterySafe(), resolveDepth() (+1 more)

### Community 51 - "Community 51"
Cohesion: 0.24
Nodes (9): axios@^1.7.7, authResponse(), persistSession(), publicUser(), resetDemoState(), call(), createCourseWithModule(), login() (+1 more)

### Community 52 - "Community 52"
Cohesion: 0.20
Nodes (11): environment, container_name, env_file, environment, ports, profiles, restart, DATABASE_URL (+3 more)

### Community 53 - "Community 53"
Cohesion: 0.18
Nodes (11): MINIO_ROOT_PASSWORD, MINIO_ROOT_USER, command, container_name, environment, image, ports, profiles (+3 more)

### Community 54 - "Community 54"
Cohesion: 0.27
Nodes (7): CardState, NEW_CARD, QUALITY, Rating, schedule(), Scheduled, now

### Community 55 - "Community 55"
Cohesion: 0.20
Nodes (10): POSTGRES_DB, POSTGRES_PASSWORD, POSTGRES_USER, container_name, environment, image, ports, restart (+2 more)

### Community 56 - "Community 56"
Cohesion: 0.47
Nodes (7): completionRate(), decorateLectureStat(), dropOffPercent(), LectureStat, LectureStatRow, watchedPercent(), getCourseAnalytics()

### Community 57 - "Community 57"
Cohesion: 0.22
Nodes (3): fetchMock, { queryOneMock }, { queryOneMock, queryMock, createJob, getJob }

### Community 58 - "Community 58"
Cohesion: 0.33
Nodes (7): DraftQuestion, emptyQuestion(), InstructorContentTools(), ModuleOption, RubricRow, Step(), @tanstack/react-query

### Community 59 - "Community 59"
Cohesion: 0.22
Nodes (9): defaults, defaults, defaults, name, runs-on, run, defaults, backend (+1 more)

### Community 60 - "Community 60"
Cohesion: 0.22
Nodes (8): container_name, depends_on, ports, profiles, restart, name, services, frontend

### Community 61 - "Community 61"
Cohesion: 0.25
Nodes (6): app, instructor, { queryMock, queryOneMock }, SqlRule, student, tokenFor()

### Community 62 - "Community 62"
Cohesion: 0.68
Nodes (5): LegalList(), LegalPage(), LegalSection(), Privacy(), Terms()

### Community 63 - "Community 63"
Cohesion: 0.32
Nodes (8): env, env, AI_SERVICE_URL, BACKEND_PORT, CORS_ORIGIN, DATABASE_URL, NODE_ENV, REDIS_URL

### Community 64 - "Community 64"
Cohesion: 0.25
Nodes (8): steps, BASE_URL, VITE_API_BASE_URL, VITE_DEMO_MODE, env, if, name, working-directory

### Community 65 - "Community 65"
Cohesion: 0.25
Nodes (8): POSTGRES_DB, POSTGRES_PASSWORD, POSTGRES_USER, env, image, options, ports, postgres

### Community 66 - "Community 66"
Cohesion: 0.25
Nodes (8): MP_SMTP_AUTH_ACCEPT_ANY, MP_SMTP_AUTH_ALLOW_INSECURE, container_name, environment, image, ports, restart, mailpit

### Community 67 - "Community 67"
Cohesion: 0.57
Nodes (8): interval, retries, test, timeout, healthcheck, healthcheck, healthcheck, healthcheck

### Community 68 - "Community 68"
Cohesion: 0.48
Nodes (5): secret(), DEV_SECRET_PLACEHOLDERS, isDevPlaceholder(), PLACEHOLDER_SET, resolveSecret()

### Community 69 - "Community 69"
Cohesion: 0.29
Nodes (5): app, paidCourse, { queryMock, queryOneMock, ordersCreate }, Rule, student

### Community 71 - "Community 71"
Cohesion: 0.29
Nodes (6): jobs, name, on, pull_request, push, branches

### Community 72 - "Community 72"
Cohesion: 0.29
Nodes (7): name, runs-on, services, e2e, image, ports, redis

### Community 74 - "Community 74"
Cohesion: 0.40
Nodes (6): depends_on, depends_on, postgres, redis, condition, condition

### Community 75 - "Community 75"
Cohesion: 0.33
Nodes (6): container_name, image, ports, restart, volumes, redis

### Community 76 - "Community 76"
Cohesion: 0.40
Nodes (4): @eslint/js@^9.39.5, typescript-eslint@^8.72.0, @eslint/js, typescript-eslint

### Community 77 - "Community 77"
Cohesion: 0.60
Nodes (4): buildCertificatePdf(), escapeText(), Line, toBytes()

### Community 78 - "Community 78"
Cohesion: 0.50
Nodes (4): name, runs-on, services, backend-integration

### Community 80 - "Community 80"
Cohesion: 0.83
Nodes (3): field(), say(), smoke-phase2.sh script

### Community 81 - "Community 81"
Cohesion: 0.83
Nodes (3): field(), say(), smoke-phase3.sh script

### Community 82 - "Community 82"
Cohesion: 0.83
Nodes (3): field(), say(), smoke-phase4.sh script

## Knowledge Gaps
- **365 isolated node(s):** `name`, `pull_request`, `branches`, `name`, `runs-on` (+360 more)
  These have ≤1 connection - possible missing edges. (Counts symbols only; 576 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **17 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `startWorkers()` connect `Community 39` to `Community 1`, `Community 38`, `Community 9`, `Community 41`, `Community 43`, `Community 50`, `Community 24`, `Community 26`, `Community 27`?**
  _High betweenness centrality (0.000) - this node is a cross-community bridge._
- **What connects `name`, `pull_request`, `branches` to the rest of the system?**
  _365 weakly-connected nodes found - possible missing edges._
- **Should `Community 0` be split into smaller, more focused modules?**
  _Cohesion score 0.056535504296698326 - nodes in this community are weakly interconnected._
- **Why does `get_settings()` connect `Community 11` to `Community 73`?**
  _High betweenness centrality (0.000) - this node is a cross-community bridge._
- **Should `Community 1` be split into smaller, more focused modules?**
  _Cohesion score 0.10221619176843058 - nodes in this community are weakly interconnected._
- **Should `Community 2` be split into smaller, more focused modules?**
  _Cohesion score 0.08182349503214495 - nodes in this community are weakly interconnected._
- **Should `Community 3` be split into smaller, more focused modules?**
  _Cohesion score 0.06352087114337568 - nodes in this community are weakly interconnected._