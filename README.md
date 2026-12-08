# FM Assistant

ভয়েস/টেক্সট কমান্ডে ফোনের কাজ নিজে নিজে করে দেওয়া Android অ্যাসিস্ট্যান্ট।
Gemini স্ক্রিন দেখে সিদ্ধান্ত নেয়, Accessibility Service ক্লিক/টাইপ/স্ক্রল করে।

## GitHub থেকে APK বানানো
1. এই ফোল্ডারের সব ফাইল একটা GitHub repo-তে আপলোড করুন (`.github` ফোল্ডারসহ)।
2. repo-র **Actions** ট্যাবে "Build FM Assistant APK" চলবে (না চললে Run workflow চাপুন)।
3. শেষ হলে রানের নিচে **Artifacts → FM-Assistant-APK** ডাউনলোড করে unzip করুন।
4. APK ইনস্টল করুন।

## ফোনে ব্যবহার
1. অ্যাপ খুলে Gemini API Key দিন (aistudio.google.com থেকে ফ্রি)।
2. **Accessibility চালু করুন** চেপে FM Assistant সার্ভিস অন করুন।
   (Android 13+ এ "Restricted setting" আসলে: Settings → Apps → FM Assistant → ⋮ → Allow restricted settings)
3. 🎤 বলুন, অথবা লিখে ▶ চালাও।
4. থামাতে ⏹ থামাও।

## নিরাপত্তা
- পাসওয়ার্ড, পেমেন্ট, OTP স্ক্রিনে এটি কাজ করবে না, এবং করানো উচিত নয়।
- API Key শুধু আপনার ফোনেই থাকে।
- Facebook-এ অতিরিক্ত অটোমেশন করলে অ্যাকাউন্ট সীমিত হতে পারে।

## পরের ধাপ
ভিডিও এডিট (FFmpeg), YouTube আপলোড (API), শিডিউল ও মেমরি।
