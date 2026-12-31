# Aura v5 — Multi-AI, Real-Time Streaming, Self-Learning Android Agent

## أبرز إضافات v5
- **تدوير تلقائي لـ 3 مزودين + عدة مفاتيح لكل مزوّد:** Gemini ↔ Groq (`openai/gpt-oss-20b`, `openai/gpt-oss-120b`, `qwen/qwen3.8-27b`, `allam-2-7b`) ↔ OpenRouter (`nvidia/nemotron-3.5-super-vl:free`).
- **تنفيذ لحظي أثناء الكلام (Streaming Partial Results):** ينفّذ *"افتح يوتيوب"* فور سماعها قبل ما تخلص بقية الجملة *"واكتب في البحث رمضان"*.
- **منع الخروج الخاطئ من التطبيق الحالي:** إضافة YouTube Music + حارس برمجي يمنع `open_app` / `home` لو مطلبتش تبديل التطبيق.
- **ذاكرة أوامر كاملة (Command Macros):** يحفظ تسلسل الخطوات الناجحة ويعيد تنفيذها مستقبلاً بـ **0 توكن**.
- **قدرات الرسم والسحب والضغط المطوّل:** `draw_path`, `draw_shape` (`circle`, `square`, `triangle`, `heart`, `star`, `line`), `drag`, `long_press`.
