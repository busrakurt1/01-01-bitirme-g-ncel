package com.cvbuilder.external;

import com.cvbuilder.dto.OptimizedCvItem;
import com.cvbuilder.dto.UserCertificateDTO;
import com.cvbuilder.dto.UserEducationDTO;
import com.cvbuilder.dto.UserLanguageDTO;
import com.cvbuilder.entity.JobPosting;
import com.cvbuilder.entity.UserProfile;
import com.cvbuilder.entity.UserSkill;
import com.cvbuilder.repository.JobPostingRepository;
import com.cvbuilder.service.TranslationService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class AiClient {

    private final TranslationService translationService;
    private final JobPostingRepository jobPostingRepository; // mevcut kodun içinde var, ileride kullanılıyor olabilir
    private final ObjectMapper objectMapper;

    /**
     * İŞ İLANI DETAYLI ANALİZİ - GÖRSELDEKİ TÜM EKSİK BİLGİLER İÇİN
     * (Yeni koddan entegre edildi)
     */
    public Map<String, Object> analyzeJobPostingDetailed(String rawJobText) {
        if (rawJobText == null || rawJobText.isBlank()) return createEmptyResponse();

        String prompt = String.format("""
                SEN BİR VERİ AYIKLAMA SİSTEMİSİN. Aşağıdaki iş ilanı metninden istenen alanları TAM OLARAK ayıkla ve SADECE JSON döndür.
                                
                KRİTİK TALİMATLAR:
                1. METİNDEN TÜM TEKNİK BECERİLERİ ÇIKAR - hiçbirini kaçırma (programlama dilleri, framework'ler, araçlar, metodolojiler, veritabanı teknolojileri, cloud servisleri, DevOps araçları, vb.)
                2. METİNDEN TÜM SORUMLULUKLARI ÇIKAR - hiçbirini kaçırma (her maddeyi ayrı bir string olarak ekle)
                3. METİNDEN TÜM BİLGİLERİ ÇIKAR - position, company, location, workType, experienceLevel, educationLevel, summary
                4. Eğer bir bilgi metinde yoksa boş string veya boş array döndür, ama VARSA mutlaka çıkar
                5. TechnicalSkills array'inde EN AZ 10-15 teknik beceri olmalı (eğer metinde varsa)
                6. Responsibilities array'inde EN AZ 5-10 sorumluluk olmalı (eğer metinde varsa)
                
                ÖZELLİKLE ŞU BİLGİLERİ METİN İÇİNDEN BUL:
                1. location: Şehir/İlçe bilgisi.
                2. workType: Hibrit, Uzaktan (Remote), Tam Zamanlı gibi çalışma modeli.
                3. experienceLevel: Stajyer, Junior, Senior gibi deneyim beklentisi.
                4. technicalSkills: Tüm teknik beceriler (Java, Python, React, Spring Boot, PostgreSQL, Docker, Kubernetes, REST API, Microservices, OOP, Design Patterns, vb.)

                ANALİZ EDİLECEK METİN:
                %s
                                
                DOLDURULACAK JSON ŞEMASI (Asla açıklama yapma, sadece JSON):
                {
                  "position": "İş başlığı",
                  "company": "Şirket adı",
                  "location": "Konum bilgisi (örn: İstanbul, Türkiye)",
                  "workType": "Çalışma modeli (örn: Hibrit veya Remote)",
                  "experienceLevel": "Aranan tecrübe (örn: 0-2 Yıl veya Stajyer)",
                  "educationLevel": "Eğitim kriteri",
                  "technicalSkills": ["skill1", "skill2", "skill3", ...],
                  "responsibilities": ["görev1", "görev2", "görev3", ...],
                  "summary": "İşin 2 cümlelik özeti"
                }
                """, rawJobText);

        try {
            String response = translationService.generateContent(prompt);
            String cleanJson = extractJsonFromResponse(response);
            return objectMapper.readValue(cleanJson, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("AI JSON Ayrıştırma Hatası: ", e);
            return createEmptyResponse();
        }
    }

    private String extractJsonFromResponse(String response) {
        if (response == null) return "{}";
        // Regex: ilk '{' ve son '}' karakterleri arasındaki bloğu alır
        String clean = response.replaceAll("(?s)^.*?(\\{.*\\}).*$", "$1").trim();
        return clean.isEmpty() ? "{}" : clean;
    }

    private Map<String, Object> createEmptyResponse() {
        Map<String, Object> map = new HashMap<>();
        String def = "Belirtilmemiş";
        map.put("position", def);
        map.put("company", "Bilinmiyor");
        map.put("location", def);
        map.put("workType", def);
        map.put("experienceLevel", def);
        map.put("educationLevel", def);
        map.put("technicalSkills", new ArrayList<String>());
        map.put("responsibilities", new ArrayList<String>());
        map.put("summary", "");
        return map;
    }

    /**
     * BİREYSEL İŞ ANALİZİ: Aday profili ile iş ilanını ATS kriterlerine göre karşılaştırır.
     */
    public String analyzeJobSubmission(UserProfile user, String rawJobText) {
        String userContext = formatUserProfile(user);
        String jobText = safe(rawJobText);

        String prompt = """
              SEN DÜNYA STANDARTLARINDA BİR KIDEMLİ TEKNİK RECRUITER VE STRATEJİK İŞ ANALİSTİSİN.
Görevin, adayın profilini bir büyüteç altına alarak iş ilanıyla "Semantik (Anlamsal)" bir karşılaştırma yapmaktır. 

### ANALİZ TALİMATLARI:
1. **Derin Karşılaştırma:** Sadece anahtar kelime eşleşmesine bakma. Adayın iş deneyimlerindeki sorumluluklarını, iş ilanındaki "Sorumluluklar" maddeleriyle eşleştir. 
2. **Kritiklik Seviyesi:** İlandaki teknolojileri "Kritik", "Destekleyici" ve "Yumuşak Beceriler" olarak sınıflandır ve analizi buna göre yap.
3. **Dil ve Kültür:** Adayın dil seviyesinin (Örn: B2), ilandaki teknik dökümantasyon okuma veya toplantı yönetme ihtiyacını karşılayıp karşılamayacağını yorumla.
4. **Çıkarım Yap:** Eğer aday "Spring Boot" biliyorsa, onun "Microservices" ve "Java" ekosistemine hakim olduğunu varsayarak yetkinlik skorunu buna göre işle.
5) ÇIKARIM YAP (INFERENCE): Eğer aday "Veritabanı süreçlerini yönettim" diyorsa, doğrudan belirtmese bile 'SQL' bildiğini varsay ve bunu "Eşleşenler" kısmında "Tecrübeden çıkarılmıştır" notuyla belirt.
6) GRUPLAMA YAP: "Microsoft Office", "Excel" ve "Powerpoint" gibi yetenekleri tek tek saymak yerine "Ofis Teknolojileri Uyumlu" şeklinde stratejik bir başlıkta birleştir.
7) SKORLAMA: Adayın bu işi yapıp yapamayacağına dair 100 üzerinden bir 'Yeterlilik Skoru' belirle.

---
### ÇIKTI FORMATI:

### 📊 Detaylı Teknik Uyumluluk Analizi
- [Stratejik Yorum]: Adayın kariyer yolculuğu bu pozisyonun evrimiyle ne kadar örtüşüyor? (En az 5 cümlelik, teknik derinliği olan bir paragraf).
- [ATS Puanı Tahmini]: 100 üzerinden bir uyum skoru ver ve nedenini açıkla.

### ✅ Eşleşen Teknik Yetkinlikler ve Deneyim Transferi
- (Adayın sahip olduğu bir yeteneğin, ilandaki tam olarak hangi problemi çözeceğini açıkla. Örn: "Adayın X projesindeki tecrübesi, ilandaki Y sisteminin kurulması için kritik önemde.")
- (En az 6 detaylı madde)

### ⚠️ Kritik Yetkinlik Boşlukları ve Operasyonel Riskler
- (Sadece eksik listesi değil; bu eksiğin işe alım sonrası oryantasyon süresini nasıl etkileyeceğini belirt.)
- (En az 6 detaylı madde)

### 💡 Mülakat İçin Teknik Soru Önerileri
- (Adayın profilinde belirsiz kalan veya ilanda çok kritik olan noktalar için adaya sorulması gereken 3 teknik soru hazırla.)

### 🎯 Teknik Sonuç ve Başvuru Durumu
- **DURUM:** [UYGUN / KISMEN UYGUN / RİSKLİ / UYGUN DEĞİL]
- **GEREKÇE:** (Verilere dayalı, nihai profesyonel karar özeti.)
---

[Aday Profili]
%s

[İş İlanı]
%s
                """.formatted(userContext, jobText);

        try {
            return translationService.generateContent(prompt);
        } catch (Exception e) {
            log.error("AI Analiz Hatası: ", e);
            return "Analiz servisine şu anda ulaşılamıyor.";
        }
    }

    /**
     * PAZAR ANALİZİ: Belirli bir uzmanlık alanı için toplanan verileri adayın profiliyle kıyaslar.
     */
    public String performMarketTrendAnalysis(String area, String aggregatedJobData, UserProfile userProfile) {
        if (area == null) area = "";
        if (aggregatedJobData == null) aggregatedJobData = "";
        String userContext = formatUserProfileForMarketAnalysis(userProfile);
        if (userContext == null) userContext = "";

        String prompt = """
            SEN ÜST DÜZEY BİR TEKNOLOJİ PAZAR ANALİSTİ VE KARİYER DANIŞMANISIN.
            Aşağıdaki veriler, veritabanında bulunan son iş ilanlarından derlenmiştir.

            ÖNEMLİ: Analizi YAPARKEN SEÇİLEN ALAN ('%s') ile ADAYIN PROFİLİNİ EŞLEŞTİR.
            Adayın mevcut profilindeki yetkinliklerini SEÇİLEN ALAN için gerekli becerilerle karşılaştır.

            GÖREVİN:
            1. SEÇİLEN ALAN ('%s') ile ilgili tüm iş ilanlarını otomatik olarak tespit et
            2. Bu ilanlardaki TEKNİK BECERİ trendlerini analiz et (daha fazla teknik yetenek odaklı)
            3. Adayın mevcut profilindeki TÜM YETKİNLİKLERİ SEÇİLEN ALAN ('%s') için gerekli becerilerle DETAYLI KARŞILAŞTIR
            4. SEÇİLEN ALAN için eksik olan her teknik beceri için ÖZEL VE KİŞİSELLEŞTİRİLMİŞ tavsiyeler sun
            5. SEÇİLEN ALAN için kişiselleştirilmiş gelişim önerileri sun

            ÖNEMLİ KURALLAR:
            - İlanları sadece başlıkla değil, içerikte geçen TEKNİK BECERİLERE göre filtrele
            - "Machine Learning" aranıyorsa "Yapay Zeka", "AI", "Veri Bilimi" gibi ilgili terimleri de dikkate al
            - İstatistiksel analiz yap: "100 ilanın 85'inde Python gerekiyor (yüzde 85)"
            - Somut ve ölçülebilir öneriler sun
            - TEKNİK BECERİLERE öncelik ver (programlama dilleri, framework'ler, araçlar, metodolojiler)

            KARİYER DANIŞMANI ÖNERİSİ İÇİN ÖZEL TALİMATLAR:
            - SEÇİLEN ALAN ('%s') ile adayın profilini EŞLEŞTİR ve karşılaştır
            - Adayın profilinde OLAN ve SEÇİLEN ALAN için uygun olan her beceriyi tespit et ve "✅ Profilinizle Eşleşen Beceriler" bölümünde listele
            - Adayın profilinde OLMAYAN ama SEÇİLEN ALAN ('%s') için iş ilanlarında ÇOK SIK GEÇEN her teknik beceri için:
              * İstatistiksel veri ver (örn: "SEÇİLEN ALAN için 100 ilanın 85'inde OOP gerekiyor (yüzde 85)")
              * SEÇİLEN ALAN bağlamında neden önemli olduğunu açıkla
              * "Pazar analizinde çok önemli" ve "bu konuyu öğrenmelisin" gibi net tavsiyeler ver
              * SEÇİLEN ALAN için nasıl öğrenilebileceğine dair pratik öneriler sun
            - Örnek format: "OOP (Object-Oriented Programming): '%s' alanı için pazar analizinde çok önemli - 100 ilanın 85'inde aranıyor (yüzde 85). Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin."

            ÇIKTI FORMATI (TÜRKÇE):

            ### 📊 GENEL PAZAR DURUMU
            - Toplam analiz edilen ilan sayısı: [sayı]
            - '%s' ile ilgili bulunan ilan sayısı: [sayı]
            - Pazar büyüklüğü ve talep eğilimleri

            ### 🔥 EN ÇOK TALEP EDİLEN TEKNİK BECERİLER (İstatistiksel)

            1. [Beceri 1] - [%X] oranında talep ediliyor ([X] ilanda geçiyor)
            2. [Beceri 2] - [%Y] oranında talep ediliyor ([Y] ilanda geçiyor)
            ...

            ### ✅ PROFİLİNİZLE EŞLEŞEN BECERİLER
            - [Beceri 1]: Bu beceriye sahipsiniz - pazar değerinizi artırıyor ✓
            - [Beceri 2]: ...

            ### ⚠️ KRİTİK EKSİK BECERİLERİNİZ VE ÖNERİLER

            Her eksik beceri için şu formatta detaylı açıklama yap:
            
            - **[Beceri Adı]**: Pazar analizinde çok önemli - [X] ilanın [Y]'sinde aranıyor (%[Z]). Bu konuyu öğrenmelisin. [Nasıl öğrenilebileceğine dair pratik öneriler]
            
            Örnek:
            - **OOP (Object-Oriented Programming)**: Pazar analizinde çok önemli - 100 ilanın 85'inde aranıyor (yüzde 85). Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin.
            - **REST API**: Pazar analizinde çok önemli - 100 ilanın 90'ında aranıyor (yüzde 90). Bu konuyu öğrenmelisin. Spring Boot veya Express.js ile REST API geliştirme projeleri yapabilirsin.

            ### 🎯 SİZE ÖZEL GELİŞİM YOL HARİTASI
            - İLK 3 AY: [En kritik 3 teknik beceri]
            - 3-6 AY: [Orta vadeli teknik hedefler]
            - 6-12 AY: [Uzun vadeli teknik uzmanlaşma]

            ### 💎 SİZİ ÖNE ÇIKARACAK "KILLER SKILLS"
            - [Niche teknik beceri 1]: Neden önemli?
            - [Niche teknik beceri 2]: Rakiplerden farkınız

            ### 📚 ÖNERİLEN ÖĞRENME KAYNAKLARI
            - [Beceri 1 için]: [Kurs/Kaynak önerisi]
            - [Beceri 2 için]: [Kurs/Kaynak önerisi]

            [TÜM İLAN VERİLERİ]
            %s

            [ADAY PROFİLİ]
            %s

            Lütfen yukarıdaki formata göre, SEÇİLEN ALAN ('%s') ile adayın profilini eşleştirerek, detaylı ve kullanışlı bir analiz hazırla.
            Özellikle SEÇİLEN ALAN için eksik teknik beceriler için "pazar analizinde çok önemli" ve "bu konuyu öğrenmelisin" gibi net tavsiyeler ver.
            """.formatted(area, area, area, area, area, area, area, aggregatedJobData, userContext, area);

        try {
            return translationService.generateContent(prompt);
        } catch (Exception e) {
            log.error("Pazar Analizi Hatası: ", e);
            return "Pazar analizi şu an gerçekleştirilemiyor.";
        }
    }

    public String formatAllJobPostingsForAI(List<JobPosting> allJobs) {
        StringBuilder sb = new StringBuilder();
        sb.append("TOPLAM İLAN SAYISI: ").append(allJobs == null ? 0 : allJobs.size()).append("\n\n");

        if (allJobs == null) return sb.toString();

        for (int i = 0; i < Math.min(allJobs.size(), 100); i++) {
            JobPosting job = allJobs.get(i);
            sb.append("--- İLAN ").append(i + 1).append(" ---\n");
            sb.append("POZİSYON: ").append(safe(job.getPosition())).append("\n");
            sb.append("GEREKLİ BECERİLER: ").append(safe(job.getRequiredSkills())).append("\n");
            String cleaned = safe(job.getCleanedText());
            sb.append("AÇIKLAMA: ")
              .append(cleaned.substring(0, Math.min(500, cleaned.length())))
              .append("...\n\n");
        }

        return sb.toString();
    }

    private String formatUserProfileForMarketAnalysis(UserProfile user) {
        if (user == null) return "Profil bilgisi bulunamadı.";

        StringBuilder sb = new StringBuilder();
        sb.append("=== TEMEL BİLGİLER ===\n");
        sb.append("Başlık/Uzmanlık: ").append(safe(user.getTitle())).append("\n");
        if (user.getTotalExperienceYear() != null) {
            sb.append("Toplam Deneyim: ").append(user.getTotalExperienceYear()).append(" yıl\n");
        }

        sb.append("\n=== TEKNİK BECERİLER ===\n");
        try {
            if (user.getSkills() != null && org.hibernate.Hibernate.isInitialized(user.getSkills()) && !user.getSkills().isEmpty()) {
                user.getSkills().forEach(skill -> sb.append("- ").append(safe(skill.getSkillName())).append("\n"));
            } else {
                sb.append("Belirtilmemiş\n");
            }
        } catch (Exception e) {
            sb.append("Belirtilmemiş\n");
        }

        sb.append("\n=== DİL BİLGİSİ ===\n");
        try {
            if (user.getLanguages() != null && org.hibernate.Hibernate.isInitialized(user.getLanguages()) && !user.getLanguages().isEmpty()) {
                user.getLanguages().forEach(lang -> sb.append("- ").append(safe(lang.getLanguage()))
                        .append(" (").append(safe(lang.getLevel())).append(")\n"));
            } else {
                sb.append("Belirtilmemiş\n");
            }
        } catch (Exception e) {
            sb.append("Belirtilmemiş\n");
        }

        sb.append("\n=== EĞİTİM ===\n");
        try {
            if (user.getEducations() != null && org.hibernate.Hibernate.isInitialized(user.getEducations()) && !user.getEducations().isEmpty()) {
                user.getEducations().forEach(edu -> sb.append("- ").append(safe(edu.getDepartment()))
                        .append(", ").append(safe(edu.getSchoolName()))
                        .append(" (").append(safe(edu.getDegree())).append(")\n"));
            } else {
                sb.append("Belirtilmemiş\n");
            }
        } catch (Exception e) {
            sb.append("Belirtilmemiş\n");
        }

        return sb.toString();
    }

    /**
     * Universal JSON analiz (JobAnalysisServiceImpl'in kullandığı metot)
     */
    public String analyzeJobPostingUniversal(String rawJobText) {
        if (rawJobText == null) rawJobText = "";

        String prompt = String.format(
                "SEN KIDEMLI BIR TEKNIK RECRUITER + IS ANALISTISIN.\n" +
                "Asagidaki is ilanini TAM OLARAK analiz et ve SADECE JSON DONDUR.\n" +
                "JSON DISINDA HICBIR SEY YAZMA. Markdown yok. Kod blogu yok.\n\n" +
                "KRITIK TALIMATLAR:\n" +
                "1. METINDEN TUM TEKNIK BECERILERI CIKAR - hicbirini kacirma (programlama dilleri, framework'ler, araclar, metodolojiler, veritabani teknolojileri, cloud servisleri, DevOps araclari, vb.)\n" +
                "2. METINDEN TUM SORUMLULUKLARI CIKAR - hicbirini kacirma (her maddeyi ayri bir string olarak ekle)\n" +
                "3. METINDEN TUM BILGILERI CIKAR - position, company, location, workType, experienceLevel, educationLevel, militaryStatus, languages, salary, summary\n" +
                "4. Eger bir bilgi metinde yoksa bos string veya bos array dondur, ama VARSA mutlaka cikar\n" +
                "5. TechnicalSkills array'inde EN AZ 10-15 teknik beceri olmali (eger metinde varsa)\n" +
                "6. Responsibilities array'inde EN AZ 5-10 sorumluluk olmali (eger metinde varsa)\n\n" +
                "JSON SCHEMA:\n" +
                "{\n" +
                "  \"position\": \"Is pozisyonu basligi (ornek: Backend Developer, Frontend Developer, Full Stack Developer)\",\n" +
                "  \"company\": \"Sirket adi\",\n" +
                "  \"location\": \"Konum bilgisi (sehir, ulke)\",\n" +
                "  \"workType\": \"Calisma modeli (Hibrit, Uzaktan, Ofis, Tam Zamanli, Part Time, vb.)\",\n" +
                "  \"experienceLevel\": \"Deneyim seviyesi (Stajyer, Junior, Mid-Level, Senior, Lead, vb.)\",\n" +
                "  \"educationLevel\": \"Egitim kriteri (Lisans, Yuksek Lisans, Doktora, vb.)\",\n" +
                "  \"militaryStatus\": \"Askerlik durumu (Yapildi, Tecilli, Muaf, vb.)\",\n" +
                "  \"languages\": [\"Ingilizce\", \"Almanca\", vb.],\n" +
                "  \"salary\": \"Maas bilgisi (varsa)\",\n" +
                "  \"summary\": \"Isin 2-3 cumlelik ozeti\",\n" +
                "  \"technicalSkills\": [\"Java\", \"Spring Boot\", \"PostgreSQL\", \"Docker\", \"Kubernetes\", \"REST API\", \"Microservices\", \"OOP\", \"Design Patterns\", vb.],\n" +
                "  \"responsibilities\": [\"Sorumluluk 1\", \"Sorumluluk 2\", \"Sorumluluk 3\", vb.]\n" +
                "}\n\n" +
                "IS ILANI METNI:\n%s\n",
                rawJobText
        );

        try {
            String response = translationService.generateContent(prompt);
            if (response == null) return "{}";
            return response.replaceAll("```json|```", "").trim();
        } catch (Exception e) {
            log.error("AI JSON Analiz Hatası: ", e);
            return "{}";
        }
    }

    public List<String> generateTailoredSummaries(UserProfile profile, String jobContext) {
        List<String> summaries = new ArrayList<>();
        
        if (profile == null) {
            summaries.add("Profesyonel kariyer hedeflerine odaklanmış, yetkin bir aday.");
            return summaries;
        }

        String rawTitle = safe(profile.getTitle());
        String userTitle = toTitleCase(rawTitle);
        String skills = getPrioritizedSkills(profile);
        int years = (profile.getTotalExperienceYear() != null) ? profile.getTotalExperienceYear() : 0;
        
        // Deneyim, proje ve yetenek bilgilerini topla
        String experiencesText = formatExperiencesForSummary(profile);
        String projectsText = formatProjectsForSummary(profile);
        String allSkills = getAllSkills(profile);

        // BATCH AI ÇAĞRISI: Tek bir çağrıda tüm özetleri iste
        boolean hasJobContext = jobContext != null && !jobContext.isBlank() && !jobContext.equals("Pozisyon: Genel Başvuru\nBeceriler: \nSorumluluklar: ");
        
        // İş ilanından yetenekleri çıkar
        String jobRequiredSkills = "";
        Set<String> jobSkillsSet = new HashSet<>();
        
        if (hasJobContext) {
            // İş ilanından teknik becerileri çıkar
            String[] contextParts = jobContext.split("\n");
            for (String part : contextParts) {
                if (part.contains("Beceriler:")) {
                    jobRequiredSkills = part.replace("Beceriler:", "").trim();
                    // Becerileri parse et
                    String[] skillsArray = jobRequiredSkills.split("[,;]");
                    for (String skill : skillsArray) {
                        String trimmed = skill.trim().toLowerCase(new Locale("tr", "TR"));
                        if (!trimmed.isEmpty()) {
                            jobSkillsSet.add(trimmed);
                        }
                    }
                }
            }
        }
        
        // Kullanıcının yeteneklerini topla
        Set<String> userSkillsSet = new HashSet<>();
        if (profile.getSkills() != null) {
            for (var skill : profile.getSkills()) {
                String skillName = safe(skill.getSkillName()).toLowerCase(new Locale("tr", "TR"));
                if (!skillName.isEmpty()) {
                    userSkillsSet.add(skillName);
                }
            }
        }
        
        // Deneyimlerdeki yetenekleri çıkar
        Set<String> experienceSkillsSet = new HashSet<>();
        if (profile.getExperiences() != null) {
            for (var exp : profile.getExperiences()) {
                String desc = safe(exp.getDescription()).toLowerCase(new Locale("tr", "TR"));
                // Yaygın teknik terimleri ara
                String[] commonTechTerms = {"java", "python", "javascript", "react", "angular", "vue", "spring", "node", "sql", "postgresql", "mysql", "mongodb", "docker", "kubernetes", "aws", "azure", "gcp", "devops", "ci/cd", "git", "rest", "api", "microservices", "agile", "scrum"};
                for (String term : commonTechTerms) {
                    if (desc.contains(term)) {
                        experienceSkillsSet.add(term);
                    }
                }
            }
        }
        
        // Eşleşen yetenekleri bul
        Set<String> matchedSkills = new HashSet<>();
        for (String userSkill : userSkillsSet) {
            for (String jobSkill : jobSkillsSet) {
                if (userSkill.contains(jobSkill) || jobSkill.contains(userSkill)) {
                    matchedSkills.add(userSkill);
                    break;
                }
            }
        }
        for (String expSkill : experienceSkillsSet) {
            for (String jobSkill : jobSkillsSet) {
                if (expSkill.contains(jobSkill) || jobSkill.contains(expSkill)) {
                    matchedSkills.add(expSkill);
                    break;
                }
            }
        }
        
        String matchedSkillsText = matchedSkills.isEmpty() ? "" : String.join(", ", matchedSkills);
        boolean hasMatchedSkills = !matchedSkills.isEmpty();
        
        try {
            // 7 farklı özet oluştur: 5 tanesi uzun, 2 tanesi kısa
            String batchPrompt = String.format(
                "CV profesyonel özetleri oluştur. %d yıl deneyim, %s. Deneyim: %s. Yetenek: %s. Proje: %s. %s " +
                "ÖNEMLİ TALİMATLAR:\n" +
                "1. TOPLAM 7 FARKLI ÖZET YAZ\n" +
                "2. İlk 5 özet ÇOK UZUN OLSUN (mevcut cümle sayısı iyi, aynı uzunlukta kal - ASLA AZ GELMESİN)\n" +
                "3. Son 2 özet DAHA KISA OLSUN (5-6 cümle)\n" +
                "4. Çok profesyonel ve ATS sistemlerine uyumlu olsun\n" +
                "5. KRİTİK: SADECE EŞLEŞEN YETENEKLERİ KULLAN - Profil yetenekleri: %s, İş ilanı yetenekleri: %s, EŞLEŞEN YETENEKLER: %s\n" +
                "6. Eşleşen yetenekler (%s) MUTLAKA metinde kullanılmalı\n" +
                "7. Deneyimlerde geçen ve iş ilanıyla eşleşen yetenekleri vurgula\n" +
                "8. İş ilanındaki ama profilde OLMAYAN yetenekleri KULLANMA\n" +
                "9. '@' gibi özel karakterler KULLANMA, sadece düz metin\n" +
                "10. Cümleler akıcı, profesyonel ve etkileyici olsun\n" +
                "11. Her özeti numara ile başlat (1., 2., 3., vb.)\n" +
                "12. Her özet birbirinden farklı olsun (farklı vurgular, farklı yaklaşımlar)\n" +
                "13. Son özet (7.): Eğer eşleşen yetenek yoksa, genel yetenekler (%s) ve deneyimler (%s) kullan\n" +
                "14. ÖNEMLİ: Tüm özetlerde cümle sayısı ASLA AZ GELMESİN, hep aynı düzeyde olsun (ilk 5 özet için minimum 5-7 cümle)\n" +
                "Örnek format:\n" +
                "1. [İlk uzun özet - eşleşen yeteneklerle]\n" +
                "2. [İkinci uzun özet - eşleşen yeteneklerle]\n" +
                "3. [Üçüncü uzun özet - eşleşen yeteneklerle]\n" +
                "4. [Dördüncü uzun özet - eşleşen yeteneklerle]\n" +
                "5. [Beşinci uzun özet - eşleşen yeteneklerle]\n" +
                "6. [Altıncı kısa özet - 5-6 cümle]\n" +
                "7. [Yedinci kısa özet - 5-6 cümle, eşleşme yoksa genel yetenekler ve deneyimler]",
                years, userTitle, 
                experiencesText.length() > 300 ? experiencesText.substring(0, 300) : experiencesText,
                allSkills.length() > 300 ? allSkills.substring(0, 300) : allSkills,
                projectsText.length() > 300 ? projectsText.substring(0, 300) : projectsText,
                hasJobContext ? "İş ilanı: " + jobContext : "",
                allSkills.length() > 200 ? allSkills.substring(0, 200) : allSkills,
                jobRequiredSkills.length() > 200 ? jobRequiredSkills.substring(0, 200) : jobRequiredSkills,
                matchedSkillsText.length() > 200 ? matchedSkillsText.substring(0, 200) : matchedSkillsText,
                matchedSkillsText.length() > 200 ? matchedSkillsText.substring(0, 200) : matchedSkillsText,
                allSkills.length() > 200 ? allSkills.substring(0, 200) : allSkills,
                experiencesText.length() > 200 ? experiencesText.substring(0, 200) : experiencesText
            );
            
            String batchResponse = translationService.generateContent(batchPrompt);
            if (batchResponse != null && !batchResponse.isBlank()) {
                // Özel karakterleri temizle (@, #, *, vb.)
                String cleaned = batchResponse
                    .replaceAll("@", "")
                    .replaceAll("#", "")
                    .replaceAll("\\*", "")
                    .replaceAll("`", "")
                    .replaceAll(">", "")
                    .trim();
                
                // Numaralı özetleri ayır
                String[] lines = cleaned.split("\n");
                StringBuilder currentSummary = new StringBuilder();
                
                for (String line : lines) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    
                    // Yeni numaralı özet başlangıcı mı kontrol et
                    if (line.matches("^\\d+[\\-\\.\\)]?\\s+.*")) {
                        // Önceki özeti ekle
                        if (currentSummary.length() > 0) {
                            String summary = currentSummary.toString().trim();
                            if (summary.length() > 20) {
                                summaries.add(summary);
                            }
                            currentSummary = new StringBuilder();
                        }
                        // Numarayı kaldır ve metni al
                        line = line.replaceAll("^\\d+[\\-\\.\\)]?\\s*", "").trim();
                        if (!line.isEmpty()) {
                            currentSummary.append(line).append(" ");
                        }
                    } else {
                        // Aynı özetin devamı
                        if (currentSummary.length() > 0 || line.length() > 20) {
                            currentSummary.append(line).append(" ");
                        }
                    }
                }
                
                // Son özeti ekle
                if (currentSummary.length() > 0) {
                    String summary = currentSummary.toString().trim();
                    if (summary.length() > 20) {
                        summaries.add(summary);
                    }
                }
                
                // Eğer parse edilemediyse, satırlara böl
                if (summaries.isEmpty()) {
                    String[] fallbackLines = cleaned.split("\n");
                    for (String line : fallbackLines) {
                        line = line.trim();
                        line = line.replaceAll("^\\d+[\\-\\.\\)]?\\s*", "").trim();
                        if (!line.isEmpty() && line.length() > 20) {
                            summaries.add(line);
                        }
                    }
                }
                
                // Cümle sayısını kontrol et ve gerekirse ekle
                for (int i = 0; i < summaries.size(); i++) {
                    String summary = summaries.get(i);
                    int sentenceCount = countSentences(summary);
                    
                    // İlk 5 özet için minimum 5 cümle, son 2 özet için minimum 5 cümle
                    int minSentences = (i < 5) ? 5 : 5;
                    
                    if (sentenceCount < minSentences) {
                        // Eksik cümleleri ekle
                        String extended = extendSummary(summary, minSentences - sentenceCount, userTitle, skills, years);
                        summaries.set(i, extended);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("AI Batch Özet oluşturulamadı: {}", e.getMessage());
        }

        // Eğer batch çağrı başarısız olduysa veya yeterli özet oluşmadıysa, basit özetler ekle
        // En az 7 özet olması için fallback özetler ekle
        while (summaries.size() < 7) {
            int index = summaries.size();
            String fallbackSummary;
            
            if (index < 5) {
                // İlk 5 özet: Çok uzun (mevcut cümle sayısı iyi)
                String skillsToUse = hasMatchedSkills ? matchedSkillsText : allSkills;
                fallbackSummary = String.format(
                    "%s deneyime sahip bir %s olarak, %s alanlarındaki yetkinliğimle değer katmayı hedefliyorum. " +
                    "Teknik yeteneklerim (%s) ve proje deneyimlerimle %s pozisyonunda başarılı olmayı hedefliyorum. " +
                    "Sürekli öğrenme ve gelişim odaklı bir yaklaşımla, ekip çalışmasına katkıda bulunmayı ve " +
                    "projelerde sorumluluk almayı tercih ediyorum. " +
                    "Problem çözme yeteneklerim ve analitik düşünme becerilerimle, karmaşık projelerde etkili çözümler üretmeyi hedefliyorum. " +
                    "İş birliği içinde çalışma ve iletişim becerilerimle, ekip içinde pozitif bir katkı sağlamayı amaçlıyorum.",
                    years > 0 ? years + " yıl" : "Yeni mezun", userTitle, skills, skillsToUse, userTitle
                );
            } else {
                // Son 2 özet: Kısa (5-6 cümle)
                // Son özet (7.): Eşleşme yoksa genel yetenekler ve deneyimler kullan
                String skillsToUse = (index == 6 && !hasMatchedSkills) ? allSkills : (hasMatchedSkills ? matchedSkillsText : allSkills);
                String expToUse = (index == 6 && !hasMatchedSkills) ? experiencesText : "";
                
                fallbackSummary = String.format(
                    "%s deneyime sahip bir %s olarak, %s alanlarındaki yetkinliğimle değer katmayı hedefliyorum. " +
                    "Teknik yeteneklerim (%s) ile %s pozisyonunda başarılı olmayı hedefliyorum. " +
                    "%s " +
                    "Sürekli öğrenme ve gelişim odaklı bir yaklaşımla, ekip çalışmasına katkıda bulunmayı tercih ediyorum. " +
                    "Problem çözme yeteneklerim ve analitik düşünme becerilerimle, karmaşık projelerde etkili çözümler üretmeyi hedefliyorum.",
                    years > 0 ? years + " yıl" : "Yeni mezun", userTitle, skills, skillsToUse, userTitle,
                    expToUse.length() > 100 ? expToUse.substring(0, 100) + "..." : expToUse
                );
            }
            summaries.add(fallbackSummary);
        }

        // Her özeti temizle (@ karakterlerini kaldır)
        List<String> cleanedSummaries = new ArrayList<>();
        for (String summary : summaries) {
            String cleaned = summary
                .replaceAll("@", "")
                .replaceAll("#", "")
                .replaceAll("\\*", "")
                .replaceAll("`", "")
                .replaceAll(">", "")
                .trim();
            if (!cleaned.isEmpty() && cleaned.length() > 20) {
                cleanedSummaries.add(cleaned);
            }
        }

        // En fazla 7 özet döndür
        return cleanedSummaries.size() > 7 ? cleanedSummaries.subList(0, 7) : cleanedSummaries;
    }

    public List<OptimizedCvItem> optimizeExperiences(UserProfile profile, JobPosting job) {
        if (profile == null || profile.getExperiences() == null || profile.getExperiences().isEmpty()) {
            return Collections.emptyList();
        }
        
        // Deneyim için 2-3 cümlelik metin oluştur
        return profile.getExperiences().stream().map(exp -> {
            String position = fixCapitalizationAndGrammar(safe(exp.getPosition()));
            String company = fixCapitalizationAndGrammar(safe(exp.getCompany()));
            String originalDesc = safe(exp.getDescription());
            List<String> descriptions = new ArrayList<>();
            
            // Orijinal açıklamayı 2-3 cümlelik metne dönüştür
            if (!originalDesc.isEmpty()) {
                // Cümleleri ayır
                String[] sentences = originalDesc.split("[.!?]+");
                List<String> validSentences = new ArrayList<>();
                
                for (String sentence : sentences) {
                    sentence = sentence.trim();
                    if (sentence.length() > 10) { // En az 10 karakterlik cümleler
                        validSentences.add(sentence);
                    }
                }
                
                // 2-3 cümle al (eğer varsa)
                int sentenceCount = Math.min(validSentences.size(), 3);
                if (sentenceCount == 0) {
                    // Hiç geçerli cümle yoksa, orijinal metni kısalt
                    String shortDesc = originalDesc.length() > 200 
                        ? originalDesc.substring(0, 197) + "..." 
                        : originalDesc;
                    descriptions.add(fixCapitalizationAndGrammar(shortDesc));
                } else {
                    // 2-3 cümleyi birleştir
                    StringBuilder descBuilder = new StringBuilder();
                    for (int i = 0; i < sentenceCount; i++) {
                        if (i > 0) descBuilder.append(" ");
                        descBuilder.append(validSentences.get(i));
                        // Cümle sonuna nokta ekle
                        if (!validSentences.get(i).endsWith(".") && 
                            !validSentences.get(i).endsWith("!") && 
                            !validSentences.get(i).endsWith("?")) {
                            descBuilder.append(".");
                        }
                    }
                    descriptions.add(fixCapitalizationAndGrammar(descBuilder.toString()));
                }
            } else {
                descriptions.add("Deneyim açıklaması belirtilmemiş.");
            }
            
            return new OptimizedCvItem(
                position,
                company,
                formatDateRange(exp.getStartDate(), exp.getEndDate()),
                descriptions
            );
        }).collect(Collectors.toList());
    }

    public List<OptimizedCvItem> optimizeProjects(UserProfile profile, JobPosting job) {
        if (profile == null || profile.getProjects() == null || profile.getProjects().isEmpty()) {
            return Collections.emptyList();
        }
        
        String jobContext = (job != null) ? buildJobContextForOptimization(job) : "";
        List<OptimizedCvItem> results = new ArrayList<>();
        
        try {
            // Tüm projeleri batch olarak optimize et - TEK PARAGRAF, 2-3 CÜMLE
            StringBuilder projectsBuilder = new StringBuilder();
            for (int i = 0; i < profile.getProjects().size(); i++) {
                var p = profile.getProjects().get(i);
                projectsBuilder.append(String.format(
                    "%d. Proje Adı: %s, Açıklama: %s\n",
                    i + 1, safe(p.getProjectName()), safe(p.getDescription())
                ));
            }
            
            String projectsText = projectsBuilder.toString();
            if (projectsText.length() > 500) {
                projectsText = projectsText.substring(0, 500) + "...";
            }
            String jobContextShort = (!jobContext.isBlank() && jobContext.length() > 200) 
                ? jobContext.substring(0, 200) + "..." 
                : jobContext;
            
            String batchPrompt = String.format(
                "Proje açıklamaları oluştur. Projeler: %s %s " +
                "ÖNEMLİ: Her proje için TEK PARAGRAF şeklinde, 2-3 cümle yaz. " +
                "Madde madde DEĞİL, akıcı bir paragraf olsun. " +
                "ATS uyumlu ve profesyonel olsun. " +
                "Her proje için numara ile başlat, sadece açıklamaları döndür.",
                projectsText,
                (!jobContextShort.isBlank()) ? "İş ilanı: " + jobContextShort : ""
            );
            
            String batchResponse = translationService.generateContent(batchPrompt);
            
            if (batchResponse != null && !batchResponse.isBlank()) {
                String[] sections = batchResponse.split("\\d+\\.\\s*");
                for (int i = 0; i < profile.getProjects().size() && i < sections.length; i++) {
                    var p = profile.getProjects().get(i);
                    String section = sections[i + 1].trim();
                    
                    // Tek paragraf olarak al (satır sonlarını kaldır)
                    String paragraph = section.replaceAll("\n", " ").trim();
                    paragraph = paragraph.replaceAll("^[\\d\\-\\.\\*\\+\\-]\\s*", "").trim();
                    
                    List<String> descriptions = new ArrayList<>();
                    if (!paragraph.isEmpty() && paragraph.length() > 10) {
                        descriptions.add(paragraph);
                    } else {
                        // Fallback: Orijinal açıklamayı kullan
                        String originalDesc = safe(p.getDescription());
                        descriptions.add(originalDesc);
                    }
                    
                    results.add(new OptimizedCvItem(
                        fixCapitalizationAndGrammar(safe(p.getProjectName())),
                        "Proje",
                        formatDateRange(p.getStartDate(), (p.getIsOngoing() != null && p.getIsOngoing()) ? null : p.getEndDate()),
                        descriptions
                    ));
                }
            }
        } catch (Exception e) {
            log.warn("AI Batch Proje optimizasyonu hatası: {}", e.getMessage());
        }
        
        // Eğer batch başarısız olduysa, her birini ayrı ayrı işle
        if (results.isEmpty() || results.size() < profile.getProjects().size()) {
            results = profile.getProjects().stream().map(p -> {
                String projectName = fixCapitalizationAndGrammar(safe(p.getProjectName()));
                String originalDesc = safe(p.getDescription());
                List<String> descriptions = new ArrayList<>();
                
                // Orijinal açıklamayı tek paragraf olarak kullan
                descriptions.add(originalDesc);
                
                return new OptimizedCvItem(
                    projectName,
                    "Proje",
                    formatDateRange(p.getStartDate(), (p.getIsOngoing() != null && p.getIsOngoing()) ? null : p.getEndDate()),
                    descriptions
                );
            }).collect(Collectors.toList());
        }
        
        return results;
    }

    public List<UserEducationDTO> optimizeEducation(UserProfile profile, JobPosting job) {
        if (profile == null || profile.getEducations() == null) return Collections.emptyList();
        return profile.getEducations().stream().map(e -> {
            // Basit düzeltmeler yap (AI çağrısı yapmadan)
            String schoolName = fixCapitalizationAndGrammar(safe(e.getSchoolName()));
            String department = fixCapitalizationAndGrammar(safe(e.getDepartment()));
            String degree = fixCapitalizationAndGrammar(safe(e.getDegree()));
            
            // Eğer okul adı boşsa, kullanıcı profilinden al
            if (schoolName == null || schoolName.isBlank()) {
                schoolName = "Belirtilmemiş";
            }
            
            return UserEducationDTO.builder()
                    .id(e.getId())
                    .schoolName(schoolName)
                    .department(department)
                    .degree(degree)
                    .startYear(safe(e.getStartYear()))
                    .graduationYear(e.getEndYear())
                    .gpa(safe(e.getGpa()))
                    .build();
        }).collect(Collectors.toList());
    }

    public List<UserLanguageDTO> optimizeLanguages(UserProfile profile, JobPosting job) {
        if (profile == null || profile.getLanguages() == null) return Collections.emptyList();
        return profile.getLanguages().stream().map(l -> UserLanguageDTO.builder()
                .id(l.getId())
                .language(safe(l.getLanguage()))
                .level(safe(l.getLevel()))
                .build()).collect(Collectors.toList());
    }

    public List<UserCertificateDTO> optimizeCertificates(UserProfile profile, JobPosting job) {
        if (profile == null || profile.getCertificates() == null) return Collections.emptyList();
        return profile.getCertificates().stream().map(c -> UserCertificateDTO.builder()
                .id(c.getId())
                .name(safe(c.getName()))
                .issuer(safe(c.getIssuer()))
                .date(safe(c.getDate()))
                .url(safe(c.getUrl()))
                .build()).collect(Collectors.toList());
    }

    public String getCareerAdvice(String jobTitle) {
        if (jobTitle == null || jobTitle.isBlank()) return "Tavsiye oluşturulamadı.";
        String prompt = "Kariyer danışmanı olarak '" + jobTitle + "' pozisyonu için trendleri ve gelişim önerilerini Türkçe maddeler halinde yaz.";
        try {
            return translationService.generateContent(prompt);
        } catch (Exception e) {
            log.error("Kariyer Tavsiyesi Hatası: ", e);
            return "Kariyer tavsiyesi şu an oluşturulamıyor.";
        }
    }

    public String analyzeMarketWithAI(String area, List<JobPosting> allJobs, UserProfile userProfile) {
        if (area == null) area = "";
        String allJobsFormatted = formatAllJobPostingsForAI(allJobs);
        if (allJobsFormatted == null) allJobsFormatted = "";
        String userContext = formatUserProfileForMarketAnalysis(userProfile);
        if (userContext == null) userContext = "";

        String prompt = """
            SEN ÜST DÜZEY BİR TEKNOLOJİ PAZAR ANALİSTİSİ VE KARİYER DANIŞMANISIN.
            KULLANICI '%s' ALANINI SEÇMİŞTİR. Aşağıda veritabanındaki tüm iş ilanları ve bir adayın profili var.

            ÖNEMLİ: Analizi YAPARKEN SEÇİLEN ALAN ('%s') ile ADAYIN PROFİLİNİ EŞLEŞTİR.
            Adayın mevcut profilindeki yetkinliklerini SEÇİLEN ALAN için gerekli becerilerle karşılaştır.

            GÖREVİN:
            1. SEÇİLEN ALAN ('%s') ile ilgili TÜM iş ilanlarını BUL (sadece başlık değil, içerikteki TEKNİK BECERİLERE göre)
            2. Bu ilanlardaki TEKNİK BECERİ TRENDLERİNİ analiz et (daha fazla teknik yetenek odaklı)
            3. Adayın mevcut profilindeki TÜM YETKİNLİKLERİ SEÇİLEN ALAN ('%s') için gerekli becerilerle DETAYLI KARŞILAŞTIR
            4. SEÇİLEN ALAN için eksik olan her teknik beceri için ÖZEL VE KİŞİSELLEŞTİRİLMİŞ tavsiyeler sun
            5. SEÇİLEN ALAN için kişiselleştirilmiş GELİŞİM YOL HARİTASI oluştur

            KARİYER DANIŞMANI ÖNERİSİ İÇİN ÖZEL TALİMATLAR:
            - SEÇİLEN ALAN ('%s') ile adayın profilini EŞLEŞTİR ve karşılaştır
            - Adayın profilinde OLAN ve SEÇİLEN ALAN için uygun olan her beceriyi tespit et ve "✅ Profilinizle Eşleşen Beceriler" bölümünde listele
            - Adayın profilinde OLMAYAN ama SEÇİLEN ALAN ('%s') için iş ilanlarında ÇOK SIK GEÇEN her teknik beceri için:
              * İstatistiksel veri ver (örn: "SEÇİLEN ALAN için 100 ilanın 85'inde OOP gerekiyor (yüzde 85)")
              * SEÇİLEN ALAN bağlamında neden önemli olduğunu açıkla
              * "Pazar analizinde çok önemli" ve "bu konuyu öğrenmelisin" gibi net tavsiyeler ver
              * SEÇİLEN ALAN için nasıl öğrenilebileceğine dair pratik öneriler sun
            - Örnek format: "OOP (Object-Oriented Programming): '%s' alanı için pazar analizinde çok önemli - Analiz edilen ilanların yüzde 85'inde aranıyor. Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin."

            ÇIKTI FORMATI (TÜRKÇE, Markdown formatında):

            ## 📊 %s İçin Pazar Analizi

            ### 📊 GENEL PAZAR DURUMU
            - Toplam analiz edilen ilan sayısı: [sayı]
            - '%s' ile ilgili bulunan ilan sayısı: [sayı]
            - Pazar büyüklüğü ve talep eğilimleri

            ### 🔥 EN ÇOK TALEP EDİLEN TEKNİK BECERİLER (İstatistiksel)

            1. [Beceri 1] - [%X] oranında talep ediliyor ([X] ilanda geçiyor)
            2. [Beceri 2] - [%Y] oranında talep ediliyor ([Y] ilanda geçiyor)
            ...

            ### ✅ PROFİLİNİZLE EŞLEŞEN BECERİLER

            - [Beceri 1]: Bu beceriye sahipsiniz - pazar değerinizi artırıyor ✓
            - [Beceri 2]: Bu beceriye sahipsiniz ✓
            ...

            ### ⚠️ KRİTİK EKSİK BECERİLERİNİZ VE ÖNERİLER

            Her eksik beceri için şu formatta detaylı açıklama yap:
            
            - **[Beceri Adı]**: Pazar analizinde çok önemli - Analiz edilen ilanların [%X]'inde aranıyor ([Y] ilanda geçiyor). Bu konuyu öğrenmelisin. [Nasıl öğrenilebileceğine dair pratik öneriler]
            
            Örnek:
            - **OOP (Object-Oriented Programming)**: Pazar analizinde çok önemli - Analiz edilen ilanların yüzde 85'inde aranıyor (85 ilanda geçiyor). Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin.
            - **REST API**: Pazar analizinde çok önemli - Analiz edilen ilanların yüzde 90'ında aranıyor (90 ilanda geçiyor). Bu konuyu öğrenmelisin. Spring Boot veya Express.js ile REST API geliştirme projeleri yapabilirsin.

            ### 🎯 SİZE ÖZEL GELİŞİM YOL HARİTASI
            - İLK 3 AY: [En kritik 3 teknik beceri]
            - 3-6 AY: [Orta vadeli teknik hedefler]
            - 6-12 AY: [Uzun vadeli teknik uzmanlaşma]

            ### 💎 SİZİ ÖNE ÇIKARACAK "KILLER SKILLS"
            - [Niche teknik beceri 1]: Neden önemli?
            - [Niche teknik beceri 2]: Rakiplerden farkınız

            ### 📚 ÖNERİLEN ÖĞRENME KAYNAKLARI
            - [Beceri 1 için]: [Kurs/Kaynak önerisi]
            - [Beceri 2 için]: [Kurs/Kaynak önerisi]

            [TÜM İLAN VERİLERİ]
            %s

            [ADAY PROFİLİ]
            %s

            Lütfen yukarıdaki formata göre, SEÇİLEN ALAN ('%s') ile adayın profilini eşleştirerek, detaylı ve kullanışlı bir analiz hazırla.
            Özellikle SEÇİLEN ALAN için eksik teknik beceriler için "pazar analizinde çok önemli" ve "bu konuyu öğrenmelisin" gibi net tavsiyeler ver.
            """.formatted(area, area, area, area, area, area, area, area, area, allJobsFormatted, userContext, area);

        try {
            return translationService.generateContent(prompt);
        } catch (Exception e) {
            log.error("AI Pazar Analizi Hatası: ", e);
            return "Pazar analizi şu an gerçekleştirilemiyor. Lütfen daha sonra tekrar deneyin.";
        }
    }

    public String getQuickMarketAnalysis(String area, List<JobPosting> relevantJobs, UserProfile userProfile) {
        if (area == null) area = "";
        String userContext = formatUserProfileForMarketAnalysis(userProfile);
        if (userContext == null) userContext = "";
        String jobsSummary = formatJobsSummaryForQuickAnalysis(relevantJobs);
        if (jobsSummary == null) jobsSummary = "";

        String prompt = """
            SEN BİR KARİYER KOÇUSUN.
            '%s' alanındaki iş ilanlarını ve adayın profilini analiz et.

            [İLAN ÖZETİ]
            %s

            [ADAY PROFİLİ]
            %s
            """.formatted(area, jobsSummary, userContext);

        try {
            return translationService.generateContent(prompt);
        } catch (Exception e) {
            log.error("Hızlı Pazar Analizi Hatası: ", e);
            return "Hızlı analiz şu an yapılamıyor.";
        }
    }

    private String formatJobsSummaryForQuickAnalysis(List<JobPosting> jobs) {
        if (jobs == null || jobs.isEmpty()) return "Bu alanda ilan bulunamadı.";

        StringBuilder sb = new StringBuilder();
        sb.append("Toplam İlan: ").append(jobs.size()).append("\n\n");

        Map<String, Integer> skillFrequency = new HashMap<>();
        for (JobPosting job : jobs) {
            if (job.getRequiredSkills() != null) {
                String[] skills = job.getRequiredSkills().split("[,;]");
                for (String skill : skills) {
                    String trimmed = skill.trim();
                    if (!trimmed.isEmpty()) {
                        skillFrequency.put(trimmed, skillFrequency.getOrDefault(trimmed, 0) + 1);
                    }
                }
            }
        }

        sb.append("En Çok Geçen Beceriler:\n");
        skillFrequency.entrySet().stream()
                .sorted((a, b) -> b.getValue().compareTo(a.getValue()))
                .limit(10)
                .forEach(entry -> {
                    double percentage = (entry.getValue() * 100.0) / jobs.size();
                    sb.append("- ").append(entry.getKey())
                      .append(": %").append(String.format("%.1f", percentage))
                      .append(" (").append(entry.getValue()).append(" ilan)\n");
                });

        return sb.toString();
    }

    /**
     * GENEL PAZAR ANALİZİ: Veritabanı olmadan, AI'ın genel bilgisiyle meslek için pazar analizi yapar.
     * Bu metod, Türkiye pazarındaki tipik iş ilanlarını ve beceri gereksinimlerini analiz eder.
     */
    public String generateGeneralMarketAnalysis(String area, UserProfile userProfile) {
        if (area == null) area = "";
        String userContext = formatUserProfileForMarketAnalysis(userProfile);
        if (userContext == null) userContext = "";
        
        // Güvenli String dönüşümü
        String safeArea = (area != null) ? area : "";
        String safeUserContext = (userContext != null) ? userContext : "";

        // StringBuilder kullanarak güvenli prompt oluşturma
        StringBuilder promptBuilder = new StringBuilder();
        promptBuilder.append("SEN TÜRKİYE İŞ PAZARI UZMANI VE KARİYER DANIŞMANISIN.\n");
        promptBuilder.append("KULLANICI '").append(safeArea).append("' ALANINI SEÇMİŞTİR. Bu seçilen alan için Türkiye pazarındaki tipik iş ilanlarını ve beceri gereksinimlerini analiz et.\n\n");
        
        promptBuilder.append("ÖNEMLİ: Analizi YAPARKEN SEÇİLEN ALAN ('").append(safeArea).append("') ile ADAYIN PROFİLİNİ EŞLEŞTİR.\n");
        promptBuilder.append("Adayın mevcut profilindeki yetkinliklerini SEÇİLEN ALAN için gerekli becerilerle karşılaştır.\n\n");
        
        promptBuilder.append("GÖREVİN:\n");
        promptBuilder.append("1. SEÇİLEN ALAN ('").append(safeArea).append("') için Türkiye'de TİPİK OLARAK ARANAN 20-25 TEKNİK BECERİYİ listele (daha fazla teknik yetenek odaklı)\n");
        promptBuilder.append("2. Bu becerilerin önem sırasına göre (en çok aranan en üstte) düzenle\n");
        promptBuilder.append("3. Adayın mevcut profilindeki TÜM YETKİNLİKLERİ SEÇİLEN ALAN ('").append(safeArea).append("') için gerekli becerilerle DETAYLI KARŞILAŞTIR\n");
        promptBuilder.append("4. SEÇİLEN ALAN için eksik olan her beceri için ÖZEL VE KİŞİSELLEŞTİRİLMİŞ tavsiyeler sun\n");
        promptBuilder.append("5. SEÇİLEN ALAN için kariyer yol haritası öner\n\n");
        
        promptBuilder.append("KRİTİK KURALLAR:\n");
        promptBuilder.append("- Sadece Türkiye pazarına özgü gerçekçi beceriler listele\n");
        promptBuilder.append("- Her meslek için o alana özel TEKNİK BECERİLERİ ÖNCELİKLENDİR (örn: Backend için OOP, Design Patterns, REST API, Database Management)\n");
        promptBuilder.append("- Makine Mühendisliği için: SolidWorks, AutoCAD, CATIA, ANSYS, MATLAB gibi teknik araçlar\n");
        promptBuilder.append("- Yazılım için: Programlama dilleri, Framework'ler, Veritabanları, Cloud teknolojileri, DevOps araçları\n");
        promptBuilder.append("- Genel becerileri de dahil et (İngilizce, Proje Yönetimi vb.) ama teknik becerilere öncelik ver\n");
        promptBuilder.append("- Somut, ölçülebilir ve iş dünyasında gerçekten aranan beceriler olsun\n\n");
        
        promptBuilder.append("KARİYER DANIŞMANI ÖNERİSİ İÇİN ÖZEL TALİMATLAR:\n");
        promptBuilder.append("- SEÇİLEN ALAN ('").append(safeArea).append("') ile adayın profilini EŞLEŞTİR ve karşılaştır\n");
        promptBuilder.append("- Adayın profilinde OLAN ve SEÇİLEN ALAN için uygun olan her beceriyi tespit et ve \"✅ Profilinizle Eşleşen Beceriler\" bölümünde listele\n");
        promptBuilder.append("- Adayın profilinde OLMAYAN ama SEÇİLEN ALAN ('").append(safeArea).append("') için pazar analizinde ÇOK ÖNEMLİ olan her beceri için:\n");
        promptBuilder.append("  * SEÇİLEN ALAN bağlamında neden önemli olduğunu açıkla (örn: '").append(safeArea).append("' alanında çalışmak için OOP bilgisi yüzde 95 oranında aranıyor)\n");
        promptBuilder.append("  * Bu becerinin SEÇİLEN ALAN için pazar analizindeki önemini vurgula\n");
        promptBuilder.append("  * \"Bu konuyu öğrenmelisin\" gibi net tavsiyeler ver\n");
        promptBuilder.append("  * SEÇİLEN ALAN için nasıl öğrenilebileceğine dair pratik öneriler sun\n");
        promptBuilder.append("- Örnek format: \"OOP (Object-Oriented Programming): '").append(safeArea).append("' alanı için pazar analizinde çok önemli - Bu alandaki pozisyonların yüzde 95'inde aranıyor. Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin.\"\n\n");
        
        promptBuilder.append("ÇIKTI FORMATI (TÜRKÇE, Markdown formatında):\n\n");
        promptBuilder.append("## 📊 ").append(safeArea).append(" İçin Pazar Analizi\n\n");
        promptBuilder.append("### 🔥 En Çok Aranan Yetkinlikler (Önem Sırasına Göre)\n\n");
        promptBuilder.append("1. [Beceri 1] - [Kısa açıklama neden önemli]\n");
        promptBuilder.append("2. [Beceri 2] - [Kısa açıklama]\n");
        promptBuilder.append("...\n");
        promptBuilder.append("20-25. [Beceri]\n\n");
        
        promptBuilder.append("### ✅ Profilinizle Eşleşen Beceriler\n\n");
        promptBuilder.append("- [Beceri 1]: Bu beceriye sahipsiniz - pazar değerinizi artırıyor ✓\n");
        promptBuilder.append("- [Beceri 2]: Bu beceriye sahipsiniz ✓\n");
        promptBuilder.append("...\n\n");
        
        promptBuilder.append("### ⚠️ Eksik Olan Kritik Becerileriniz ve Öneriler\n\n");
        promptBuilder.append("Her eksik beceri için şu formatta detaylı açıklama yap:\n\n");
        promptBuilder.append("- **[Beceri Adı]**: Pazar analizinde çok önemli - [Bu alan] pozisyonlarının [YÜZDE]'inde aranıyor. Bu konuyu öğrenmelisin. [Nasıl öğrenilebileceğine dair pratik öneriler]\n\n");
        promptBuilder.append("Örnek:\n");
        promptBuilder.append("- **OOP (Object-Oriented Programming)**: Pazar analizinde çok önemli - Backend pozisyonlarının yüzde 95'inde aranıyor. Bu konuyu öğrenmelisin. Java veya Python ile OOP prensiplerini öğrenmeye başlayabilirsin.\n");
        promptBuilder.append("- **REST API**: Pazar analizinde çok önemli - Web geliştirme pozisyonlarının yüzde 90'ında aranıyor. Bu konuyu öğrenmelisin. Spring Boot veya Express.js ile REST API geliştirme projeleri yapabilirsin.\n\n");
        
        promptBuilder.append("### 🎯 Gelişim Yol Haritanız\n\n");
        promptBuilder.append("**İLK 3 AY:**\n");
        promptBuilder.append("- [En kritik 3 teknik beceri]\n");
        promptBuilder.append("- [Öğrenme kaynakları önerileri]\n\n");
        promptBuilder.append("**3-6 AY:**\n");
        promptBuilder.append("- [Orta vadeli teknik hedefler]\n");
        promptBuilder.append("- [Pratik uygulama önerileri]\n\n");
        promptBuilder.append("**6-12 AY:**\n");
        promptBuilder.append("- [Uzun vadeli teknik uzmanlaşma alanları]\n");
        promptBuilder.append("- [Sertifikasyon ve ileri eğitim önerileri]\n\n");
        
        promptBuilder.append("### 💡 Ek Öneriler\n\n");
        promptBuilder.append("[Kariyer gelişimi için ek stratejik tavsiyeler]\n\n");
        promptBuilder.append("---\n\n");
        promptBuilder.append("[ADAY PROFİLİ]\n");
        promptBuilder.append(safeUserContext).append("\n\n");
        promptBuilder.append("Lütfen yukarıdaki formata göre, SEÇİLEN ALAN ('").append(safeArea).append("') ile adayın profilini eşleştirerek, Türkiye iş pazarı gerçeklerine uygun, detaylı ve kullanışlı bir analiz hazırla.\n");
        promptBuilder.append("Özellikle SEÇİLEN ALAN için eksik beceriler için \"pazar analizinde çok önemli\" ve \"bu konuyu öğrenmelisin\" gibi net tavsiyeler ver.\n");
        
        String prompt = promptBuilder.toString();

        try {
            String result = translationService.generateContent(prompt);
            if (result != null && !result.trim().isEmpty() && result.trim().length() > 50) {
                return result;
            } else {
                log.warn("AI'dan kısa veya boş analiz döndü");
                return null;
            }
        } catch (Exception e) {
            log.error("Genel Pazar Analizi Hatası: ", e);
            return null;
        }
    }

    /**
     * GENEL PAZAR BECERİLERİ: Meslek için tipik olarak aranan becerileri JSON formatında döndürür.
     * Bu metod, veritabanı olmadan AI'ın genel bilgisiyle beceri listesi üretir.
     */
    public String generateGeneralMarketSkills(String area) {
        String prompt = String.format(
                "SEN TÜRKİYE İŞ PAZARI UZMANISIN.\n" +
                "'%s' alanı için Türkiye'de TİPİK OLARAK ARANAN becerileri analiz et.\n" +
                "SADECE JSON DÖNDÜR, başka açıklama yapma.\n\n" +
                "JSON FORMATI:\n" +
                "{\n" +
                "  \"skills\": [\n" +
                "    {\"name\": \"Beceri Adı\", \"frequency\": 85, \"importance\": \"Yüksek/Orta/Düşük\"},\n" +
                "    {\"name\": \"Beceri Adı\", \"frequency\": 75, \"importance\": \"Yüksek\"}\n" +
                "  ]\n" +
                "}\n\n" +
                "KURALLAR:\n" +
                "- En az 20, en fazla 30 TEKNİK BECERİ listele (daha fazla teknik yetenek odaklı)\n" +
                "- Frequency: Bu becerinin iş ilanlarında geçme yüzdesi (0-100 arası)\n" +
                "  - Yüksek talep: 70-100\n" +
                "  - Orta talep: 40-69\n" +
                "  - Düşük talep: 10-39\n" +
                "- Importance: Becerinin kritikliği\n" +
                "- Becerileri önem sırasına göre sırala (frequency yüksekten düşüğe)\n" +
                "- Sadece gerçekçi, Türkiye pazarında aranan beceriler ekle\n" +
                "- TEKNİK BECERİLERE ÖNCELİK VER:\n" +
                "  * Yazılım için: Programlama dilleri (Java, Python, JavaScript, C#, Go, vb.), Framework'ler (Spring Boot, React, Angular, Django, vb.), Veritabanları (PostgreSQL, MySQL, MongoDB, vb.), Cloud teknolojileri (AWS, Azure, GCP), DevOps araçları (Docker, Kubernetes, CI/CD), API geliştirme (REST, GraphQL), OOP, Design Patterns\n" +
                "  * Makine Mühendisliği için: SolidWorks, AutoCAD, CATIA, ANSYS, MATLAB, Inventor, Fusion 360\n" +
                "  * Elektrik-Elektronik için: PLC programlama, Arduino, Raspberry Pi, PCB tasarım araçları\n" +
                "  * Her meslek için o alana özel teknik araçlar ve metodolojiler\n" +
                "- Genel becerileri (İngilizce, Proje Yönetimi) de dahil et ama teknik becerilere öncelik ver\n\n" +
                "MESLEK/ALAN: %s",
                area, area
        );

        try {
            String response = translationService.generateContent(prompt);
            if (response == null) return "{\"skills\":[]}";
            // JSON bloğunu temizle
            String cleanJson = response.replaceAll("```json|```", "").trim();
            // İlk { ve son } arasındaki içeriği al
            int firstBrace = cleanJson.indexOf('{');
            int lastBrace = cleanJson.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                return cleanJson.substring(firstBrace, lastBrace + 1);
            }
            return cleanJson;
        } catch (Exception e) {
            log.error("Genel Pazar Becerileri Hatası: ", e);
            return "{\"skills\":[]}";
        }
    }

    private String formatUserProfile(UserProfile user) {
        if (user == null) return "Profil bilgisi bulunamadı.";

        StringBuilder sb = new StringBuilder();
        sb.append("=== TEMEL BİLGİLER ===\n");
        sb.append("Başlık: ").append(safe(user.getTitle())).append("\n");
        if (user.getTotalExperienceYear() != null) sb.append("Toplam Deneyim: ").append(user.getTotalExperienceYear()).append(" yıl\n");

        sb.append("\n=== ANALİZ İÇİN KRİTİK YETKİNLİKLER (TEKNİK + DİL) ===\n");
        List<String> combinedCapabilities = new ArrayList<>();

        if (user.getLanguages() != null && !user.getLanguages().isEmpty()) {
            user.getLanguages().stream()
                    .map(l -> "DİL: " + safe(l.getLanguage()) + " (Seviye: " + safe(l.getLevel()) + ")")
                    .forEach(combinedCapabilities::add);
        }

        if (user.getSkills() != null) {
            user.getSkills().stream().map(UserSkill::getSkillName).forEach(combinedCapabilities::add);
        }
        sb.append(String.join(", ", combinedCapabilities)).append("\n");

        if (user.getExperiences() != null && !user.getExperiences().isEmpty()) {
            sb.append("\n=== DENEYİM ÖZETİ ===\n");
            user.getExperiences().stream().limit(5).forEach(exp -> sb.append("- ").append(safe(exp.getPosition()))
                    .append(" @ ").append(safe(exp.getCompany()))
                    .append(" (").append(formatDateRange(exp.getStartDate(), exp.getEndDate())).append(")\n"));
        }

        if (user.getEducations() != null && !user.getEducations().isEmpty()) {
            sb.append("\n=== EĞİTİM ===\n");
            user.getEducations().forEach(edu -> sb.append("- ").append(safe(edu.getDepartment()))
                    .append(", ").append(safe(edu.getSchoolName()))
                    .append(" (").append(safe(edu.getDegree())).append(")\n"));
        }

        sb.append("\n=== EK BİLGİLER ===\n");
        String ms = safe(user.getMilitaryStatus());
        if (!ms.isBlank()) sb.append("Askerlik Durumu: ").append(ms).append("\n");

        return sb.toString();
    }

    private String getPrioritizedSkills(UserProfile profile) {
        if (profile == null || profile.getSkills() == null || profile.getSkills().isEmpty()) return "Mesleki Yetkinlikler";
        return profile.getSkills().stream().limit(5).map(UserSkill::getSkillName).collect(Collectors.joining(", "));
    }

    private String fixGrammarStrict(String text) {
        if (text == null || text.length() < 10) return text;
        try {
            String res = translationService.generateContent("Aşağıdaki metni anlamını bozmadan profesyonel bir dille ve imla kurallarına uygun olarak düzelt: " + text);
            return res != null ? res.trim() : text;
        } catch (Exception e) {
            return text;
        }
    }

    private String findIntersection(String text, String skills) {
        if (text == null || skills == null || skills.isBlank()) return "";
        Set<String> match = new HashSet<>();
        String tLower = text.toLowerCase(new Locale("tr", "TR"));
        for (String s : skills.split("[,;]")) {
            String sTrim = s.trim().toLowerCase(new Locale("tr", "TR"));
            if (!sTrim.isEmpty() && tLower.contains(sTrim)) match.add(s.trim());
        }
        return String.join(", ", match);
    }

    private String toTitleCase(String input) {
        if (input == null || input.isEmpty()) return "";
        return Arrays.stream(input.trim().split("\\s+"))
                .map(w -> w.isEmpty() ? "" : Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(new Locale("tr", "TR")))
                .collect(Collectors.joining(" "));
    }

    private String safe(String text) {
        return (text == null || text.equalsIgnoreCase("null")) ? "" : text.trim();
    }

    private String formatDateRange(String start, String end) {
        String s = (start != null && !start.isBlank()) ? start : "Belirtilmemiş";
        String e = (end != null && !end.isBlank()) ? end : "Devam Ediyor";
        return s + " - " + e;
    }

    private String formatExperiencesForSummary(UserProfile profile) {
        if (profile == null || profile.getExperiences() == null || profile.getExperiences().isEmpty()) {
            return "Deneyim bilgisi bulunmamaktadır";
        }
        return profile.getExperiences().stream()
                .limit(3)
                .map(exp -> safe(exp.getPosition()) + " @ " + safe(exp.getCompany()) + 
                     " (" + formatDateRange(exp.getStartDate(), exp.getEndDate()) + ")")
                .collect(Collectors.joining("; "));
    }

    private String formatProjectsForSummary(UserProfile profile) {
        if (profile == null || profile.getProjects() == null || profile.getProjects().isEmpty()) {
            return "Proje bilgisi bulunmamaktadır";
        }
        return profile.getProjects().stream()
                .limit(3)
                .map(p -> safe(p.getProjectName()) + ": " + safe(p.getDescription()))
                .collect(Collectors.joining("; "));
    }

    private String getAllSkills(UserProfile profile) {
        if (profile == null || profile.getSkills() == null || profile.getSkills().isEmpty()) {
            return "Yetenek bilgisi bulunmamaktadır";
        }
        return profile.getSkills().stream()
                .map(UserSkill::getSkillName)
                .collect(Collectors.joining(", "));
    }

    private String fixCapitalizationAndGrammar(String text) {
        if (text == null || text.isBlank()) return text;
        
        // Basit düzeltmeler yap (AI çağrısı yapmadan)
        String fixed = text.trim();
        
        // Yaygın yazım hatalarını düzelt (büyük/küçük harf duyarsız)
        fixed = fixed.replaceAll("(?i)\\brubby\\b", "Ruby");
        fixed = fixed.replaceAll("(?i)\\bruby\\b", "Ruby");
        fixed = fixed.replaceAll("(?i)\\bjava\\b", "Java");
        fixed = fixed.replaceAll("(?i)\\bpython\\b", "Python");
        fixed = fixed.replaceAll("(?i)\\bjavascript\\b", "JavaScript");
        fixed = fixed.replaceAll("(?i)\\btypescript\\b", "TypeScript");
        fixed = fixed.replaceAll("(?i)\\breact\\b", "React");
        fixed = fixed.replaceAll("(?i)\\bangular\\b", "Angular");
        fixed = fixed.replaceAll("(?i)\\bvue\\b", "Vue");
        fixed = fixed.replaceAll("(?i)\\bnode\\.js\\b", "Node.js");
        fixed = fixed.replaceAll("(?i)\\bnodejs\\b", "Node.js");
        fixed = fixed.replaceAll("(?i)\\boop\\b", "OOP");
        fixed = fixed.replaceAll("(?i)\\bagile\\b", "Agile");
        fixed = fixed.replaceAll("(?i)\\bdevops\\b", "DevOps");
        fixed = fixed.replaceAll("(?i)\\bai\\b", "AI");
        fixed = fixed.replaceAll("(?i)\\bsql\\b", "SQL");
        fixed = fixed.replaceAll("(?i)\\bnosql\\b", "NoSQL");
        fixed = fixed.replaceAll("(?i)\\bgit\\b", "Git");
        fixed = fixed.replaceAll("(?i)\\bdocker\\b", "Docker");
        fixed = fixed.replaceAll("(?i)\\bkubernetes\\b", "Kubernetes");
        fixed = fixed.replaceAll("(?i)\\baws\\b", "AWS");
        fixed = fixed.replaceAll("(?i)\\bazure\\b", "Azure");
        fixed = fixed.replaceAll("(?i)\\bgcp\\b", "GCP");
        fixed = fixed.replaceAll("(?i)\\bc\\#\\b", "C#");
        fixed = fixed.replaceAll("(?i)\\bc\\+\\+\\b", "C++");
        fixed = fixed.replaceAll("(?i)\\bhtml\\b", "HTML");
        fixed = fixed.replaceAll("(?i)\\bcss\\b", "CSS");
        fixed = fixed.replaceAll("(?i)\\bjson\\b", "JSON");
        fixed = fixed.replaceAll("(?i)\\bxml\\b", "XML");
        fixed = fixed.replaceAll("(?i)\\brest\\b", "REST");
        fixed = fixed.replaceAll("(?i)\\bapi\\b", "API");
        fixed = fixed.replaceAll("(?i)\\bhttp\\b", "HTTP");
        fixed = fixed.replaceAll("(?i)\\bhttps\\b", "HTTPS");
        fixed = fixed.replaceAll("(?i)\\bmysql\\b", "MySQL");
        fixed = fixed.replaceAll("(?i)\\bpostgresql\\b", "PostgreSQL");
        fixed = fixed.replaceAll("(?i)\\bmongodb\\b", "MongoDB");
        fixed = fixed.replaceAll("(?i)\\bredis\\b", "Redis");
        fixed = fixed.replaceAll("(?i)\\bspring\\b", "Spring");
        fixed = fixed.replaceAll("(?i)\\bdjango\\b", "Django");
        fixed = fixed.replaceAll("(?i)\\bflask\\b", "Flask");
        fixed = fixed.replaceAll("(?i)\\bexpress\\b", "Express");
        fixed = fixed.replaceAll("(?i)\\bscrum\\b", "Scrum");
        fixed = fixed.replaceAll("(?i)\\bkanban\\b", "Kanban");
        fixed = fixed.replaceAll("(?i)\\bjira\\b", "Jira");
        fixed = fixed.replaceAll("(?i)\\bjenkins\\b", "Jenkins");
        fixed = fixed.replaceAll("(?i)\\bterraform\\b", "Terraform");
        fixed = fixed.replaceAll("(?i)\\bansible\\b", "Ansible");
        fixed = fixed.replaceAll("(?i)\\bkubernetes\\b", "Kubernetes");
        fixed = fixed.replaceAll("(?i)\\bci/cd\\b", "CI/CD");
        fixed = fixed.replaceAll("(?i)\\bmicroservices\\b", "Microservices");
        fixed = fixed.replaceAll("(?i)\\bgraphql\\b", "GraphQL");
        fixed = fixed.replaceAll("(?i)\\bwebsocket\\b", "WebSocket");
        
        // Küçük harfle yazılmış teknik terimleri büyük harfe çevir (eğer tamamen küçük harfliyse)
        // Önce teknik terimleri kontrol et, sonra genel başlık case uygula
        if (fixed.length() > 0) {
            // Eğer tüm metin küçük harfliyse ve teknik terim değilse, Title Case uygula
            if (fixed.equals(fixed.toLowerCase()) && !isTechnicalTerm(fixed)) {
                fixed = toTitleCase(fixed);
            } else if (fixed.equals(fixed.toUpperCase()) && fixed.length() > 1) {
                // Tüm büyük harfliyse, sadece ilk harfi büyük yap (Title Case)
                fixed = Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1).toLowerCase(new Locale("tr", "TR"));
            } else {
                // İlk harfi büyük yap
                fixed = Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1);
            }
        }
        
        return fixed;
    }
    
    private boolean isTechnicalTerm(String text) {
        // Teknik terimler listesi (kısaltmalar ve özel isimler)
        String[] techTerms = {"OOP", "SQL", "NoSQL", "API", "REST", "AWS", "Azure", "GCP", "CI/CD", "HTML", "CSS", "JSON", "XML", "HTTP", "HTTPS", "AI", "DevOps", "Node.js", "C#", "C++"};
        String upperText = text.toUpperCase();
        for (String term : techTerms) {
            if (upperText.equals(term) || upperText.contains(term)) {
                return true;
            }
        }
        return false;
    }

    private String buildJobContextForOptimization(JobPosting job) {
        if (job == null) return "";
        StringBuilder sb = new StringBuilder();
        if (job.getPosition() != null) sb.append("Pozisyon: ").append(job.getPosition()).append(". ");
        if (job.getRequiredSkills() != null && !job.getRequiredSkills().isBlank()) {
            sb.append("Gereken Yetenekler: ").append(job.getRequiredSkills()).append(". ");
        }
        if (job.getResponsibilities() != null && !job.getResponsibilities().isBlank()) {
            sb.append("Sorumluluklar: ").append(job.getResponsibilities()).append(". ");
        }
        return sb.toString();
    }
    
    private int countSentences(String text) {
        if (text == null || text.isBlank()) return 0;
        // Cümle sonu işaretlerine göre say
        String[] sentences = text.split("[.!?]+");
        int count = 0;
        for (String s : sentences) {
            if (s.trim().length() > 10) { // En az 10 karakterlik cümle sayılır
                count++;
            }
        }
        return count;
    }
    
    private String extendSummary(String summary, int additionalSentences, String userTitle, String skills, int years) {
        if (additionalSentences <= 0) return summary;
        
        String[] extensionTemplates = {
            "Teknik yeteneklerim ve deneyimlerimle %s pozisyonunda başarılı olmayı hedefliyorum.",
            "Sürekli öğrenme ve gelişim odaklı bir yaklaşımla, ekip çalışmasına katkıda bulunmayı tercih ediyorum.",
            "Problem çözme yeteneklerim ve analitik düşünme becerilerimle, karmaşık projelerde etkili çözümler üretmeyi hedefliyorum.",
            "İş birliği içinde çalışma ve iletişim becerilerimle, ekip içinde pozitif bir katkı sağlamayı amaçlıyorum.",
            "Yenilikçi yaklaşımlar ve modern teknolojiler konusundaki bilgimle, projelerde değer yaratmayı hedefliyorum.",
            "Detaylara dikkat eden ve kaliteli iş çıktıları üreten bir profesyonel olarak, organizasyonun hedeflerine katkıda bulunmayı planlıyorum.",
            "%s alanlarındaki yetkinliğimle değer katmayı hedefliyorum.",
            "Proje yönetimi ve ekip koordinasyonu konusundaki deneyimlerimle, başarılı sonuçlar elde etmeyi hedefliyorum."
        };
        
        StringBuilder extended = new StringBuilder(summary);
        for (int i = 0; i < additionalSentences && i < extensionTemplates.length; i++) {
            String extension = String.format(extensionTemplates[i], userTitle, skills);
            extended.append(" ").append(extension);
        }
        
        return extended.toString().trim();
    }
}
