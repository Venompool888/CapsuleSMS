package io.github.venompool888.capsulesms.sms;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative, entirely local multilingual OTP parser with exact match spans. */
public final class OtpParser {
    private static final int MAX_INPUT_LENGTH = 4096;

    private static final Pattern KEYWORD = Pattern.compile(
            "验证码|驗證碼|验证密码|驗證密碼|校验码|校驗碼|登录代码|登入代碼|登入代码|登錄代碼|"
                    + "动态(?:验证)?码|動態(?:驗證)?碼|动态密码|動態密碼|一次性密码|一次性密碼|"
                    + "短信码|簡訊碼|交易码|Apple\\s*(?:账户|帳戶)\\s*(?:代码|代碼)|"
                    + "(?:输入|輸入)\\s*(?:代码|代碼)(?=\\s*[0-9]{4,8}\\s*以(?:确认|確認).{0,32}(?:注册|註冊|登录|登入))|"
                    + "(?<![а-яё])код(?:\\s*(?:подтверждения|доступа|входа|авторизации|безопасности|проверки|активации|сброса|для\\s+входа|из\\s+(?:смс|sms)))?|"
                    + "проверочный\\s+код|одноразовый\\s+(?:код|пароль)|разовый\\s+(?:код|пароль)|"
                    + "смс[-\\s]*код|секретный\\s+код|пароль\\s+(?:подтверждения|для\\s+входа|входа)|пин[-\\s]*код|"
                    + "[0-9]+[-\\s]*значн(?:ый|ого)\\s+код|"
                    + "best[äa]tigungscode|sicherheitscode|verifizierungscode|einmalcode|einmalpasswort|"
                    + "freischaltcode|anmeldecode|zugangscode|aktivierungscode|sms[-\\s]*code|\\btan\\b|"
                    + "\\botp\\b|verification\\s*(?:code|number)|verify\\s*code|passcode|"
                    + "security\\s*code|secret\\s*code|login\\s*code|sign[-\\s]*in\\s*code|"
                    + "authentication\\s*(?:code|number)|confirmation\\s*code|"
                    + "(?:access|authorization|activation|unlock|recovery)\\s*code|"
                    + "one[-\\s]*time\\s*(?:password|code)|temporary\\s*password|"
                    + "[0-9]+[-\\s]*digit\\s*code|\\bpin(?:\\s*code)?\\b|pin\\s*[码碼]|"
                    + "(?:delivery|verification|security|temporary)\\s*pin|"
                    + "one[-\\s]*time\\s*pin|share\\s+(?:your\\s+)?pin|your\\s+pin|pin\\s+is|"
                    + "your\\s+(?:login\\s+)?code|code\\s+is",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DISTANT_EXPLICIT_CODE = Pattern.compile(
            "[0-9]+[-\\s]*digit\\s*code|[0-9]+[-\\s]*значн(?:ый|ого)\\s+код|[0-9]+[-\\s]*stellig(?:er|en)?\\s+code",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern CANDIDATE = Pattern.compile(
            "(?<![A-Za-z0-9])("
                    + "(?<![0-9A-Za-z-])[0-9]{3}[- \u00A0][0-9]{3}(?![0-9A-Za-z-]|[- \u00A0][0-9])"
                    + "|(?<![A-Za-z0-9-])[A-Z0-9]{3}-[A-Z0-9]{3}(?![A-Za-z0-9-])"
                    + "|[0-9]{4,8}"
                    + "|[A-Za-z0-9]{4,10}"
                    + ")(?![A-Za-z0-9])");

    private static final Pattern NUMERIC_SEGMENT = Pattern.compile("^[0-9]{3}[- \u00A0][0-9]{3}$");

    private static final Pattern NON_OTP_ALPHANUMERIC = Pattern.compile(
            "^(?:[0-9]{1,2}(?:st|nd|rd|th)"
                    + "|[0-9]{1,4}(?:am|pm|hr|hrs|min|mins|sec|secs|day|days|wk|wks|mo|mos|yr|yrs"
                    + "|mb|gb|tb|kb|kg|km|cm|mm|px|ms|hz|fps))$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern VALIDITY = Pattern.compile(
            "([0-9]{1,2})\\s*(?:分钟|分鐘|min(?:ute)?s?|minuten|мин(?:ут[аы]?)?(?![а-яё]))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern MONEY_CONTEXT = Pattern.compile(
            "(?:¥|￥|\\$|€|£|₹|₩|₽|元|руб\\.?|рубл(?:я|ей|ь)?|金额|金額|支付|支出|收入|余额|餘額|账单|賬單|"
                    + "сумм[аы]|оплат[аы]|плат[её]ж|списани[ея]|пополнени[ея]|баланс|"
                    + "betrag|zahlung|preis|price|amount|paid|payment)\\s*[0-9,.]*$|"
                    + "^[0-9,.]*\\s*(?:元|rmb|cny|aud|usd|eur|gbp|inr|krw|jpy|rub|₽|руб\\.?|рубл(?:я|ей|ь)?)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern TIME_OR_DATE = Pattern.compile(
            "(?:^|\\D)(?:20[0-9]{2}[-/.])?[01]?[0-9][-/.:][0-3]?[0-9](?:\\D|$)");

    private static final Pattern CONTACT_CONTEXT = Pattern.compile(
            "拨打|撥打|致电|致電|联系客服|聯繫客服|客服(?:电话|電話|热线|熱線)?|热线|熱線|详询|詳詢|咨询|諮詢|"
                    + "发送至|發送至|回复至|回覆至|"
                    + "позвонит[еь]|звонит[еь]|телефон|горяч(?:ая|ей)\\s+лини[яи]|служба\\s+поддержки|поддержк[аи]|"
                    + "kundenservice|hotline|anrufen|call|contact|customer\\s*service",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REFERENCE_CONTEXT = Pattern.compile(
            "订单|訂單|订购|訂購|套餐|编号|編號|流水号|流水號|参考号|參考號|快递|快遞|物流|运单|運單|航班|预约|預約|"
                    + "优惠|優惠|折扣|兑换|兌換|"
                    + "заказ|доставк[аи]|посылк[аи]|трек[-\\s]?номер|отправлени[ея]|рейс|брон[ьи]|бронировани[ея]|"
                    + "промо[-\\s]?код|скидк[аи]|купон|квитанци[яи]|договор|заявк[аи]|"
                    + "bestellnummer|sendungsnummer|rabattcode|gutschein|"
                    + "order|reference|tracking|booking|flight|subscription|plan|"
                    + "promo|promotional|coupon|discount|voucher|redeem",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern PRECEDING_NON_AUTH_LABEL = Pattern.compile(
            "(?:尾号|尾號|卡号|卡號|错误码|錯誤碼|邮编|郵編|"
                    + "(?:customer\\s+access|account|order|biller|promo|promotional|discount|coupon|"
                    + "voucher|gift|referral|pickup|pick-up|postal|zip|error|booking|reference|tracking)"
                    + "\\s+(?:code|number)|"
                    + "card\\s+ending(?:\\s+in)?|"
                    + "redeem\\s+(?:your\\s+|this\\s+|the\\s+)?code|"
                    + "промо[-\\s]?код|почтовый\\s+индекс|ошибк[аи]|"
                    + "fehlercode|postleitzahl|rabattcode)"
                    + "\\s*(?:is|in|for)?\\s*[:：=#-]?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SECRECY = Pattern.compile(
            "请勿(?:泄露|告知|分享|转发)|請勿(?:洩露|告知|分享|轉發)|不要(?:泄露|分享|告诉|洩露|告訴)|切勿(?:泄露|告知|洩露)|"
                    + "никому\\s+не\\s+(?:сообщайте|называйте|передавайте|показывайте|отправляйте)|"
                    + "не\\s+(?:сообщайте|передавайте|делитесь|разглашайте)|"
                    + "nicht\\s+weitergeben|geheim\\s+halten|"
                    + "do\\s*not\\s*share|don't\\s*share|never\\s*share|keep\\s*(?:it\\s*)?secret",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern AUTH_CONTEXT = Pattern.compile(
            "登录|登入|登錄|注册|註冊|重置|认证|認證|验证身份|驗證身份|"
                    + "вход|войти|авторизаци[яи]|регистраци[яи]|сброс|восстановлени[ея]|подтверждени[ея]|подтвердить|"
                    + "anmeldung|anmelden|bestätigen|verifizieren|"
                    + "login|log\\s*in|sign\\s*in|register|reset|authenticate|confirm",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern URL = Pattern.compile(
            "(?:https?://|www\\.)\\S+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Explicit high-precision brand & format templates (aligned with FluidCapsule, excluding "Shop").
    private static final String RAW_CODE =
            "(?:[0-9]{3}[- \u00A0][0-9]{3}|(?<![A-Za-z0-9-])[A-Za-z0-9]{3}-[A-Za-z0-9]{3}(?![A-Za-z0-9-])"
                    + "|[0-9]{4,8}|[A-Za-z0-9]{4,10})";
    private static final String TEMPLATE_CODE =
            "(?<![A-Za-z0-9])(?:(?:G-)(?<gcode>[0-9]{4,8})|(?<code>" + RAW_CODE + "))(?![A-Za-z0-9])";
    private static final String KNOWN_BRANDS =
            "(?:Uber|Boost(?:\\s+Mobile)?|Telstra|WeChat|Weixin|WhatsApp|Telegram|"
                    + "Revolut|PAYTR|MEXC|Woolworths|Flybuys|Monese|Gojek|CBA|NetBank|"
                    + "ING|Samsung|CoinJar|Octopus|Wise|Life360|Facebook|Instagram|"
                    + "Telekom|DoorDash|Microsoft|CoinFlip|Westpac|Swyftx|Google|Apple|"
                    + "Afterpay|Slack|Meta|PayPal)";

    private static final List<Pattern> EXPLICIT_TEMPLATES = buildExplicitTemplates();

    private static List<Pattern> buildExplicitTemplates() {
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        String[] specs = {
                "\\bSMS[-\\s]*code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\benter\\s+" + TEMPLATE_CODE + "\\s+SMS\\s+code\\b",
                TEMPLATE_CODE + "\\s+is\\s+your\\s+verification\\s*,\\s*expires\\s+in\\b",
                "\\byour\\s+code\\s+for\\s+authorization[^\\n]{0,100}?[:：]\\s*" + TEMPLATE_CODE,
                "\\bfinish\\s+creating\\s+your\\s+PayID[^\\n]{0,40}?enter\\s+the\\s+code\\s+" + TEMPLATE_CODE,
                "\\byour\\s+code\\s+to\\s+transfer\\s+to\\s+Telstra\\s+is\\s+" + TEMPLATE_CODE,
                "\\bNetCode\\b[^\\n]{0,100}?(?:\\bis(?:\\s*[:：=])?|[:：=])\\s*" + TEMPLATE_CODE,
                "\\bTelegram\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\bPAYTR\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "(?:\\[MEXC\\]|\\bMEXC\\b)[^\\n]{0,24}?\\bcode\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\b(?:your\\s+)?WhatsApp\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\bCoinFlip\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\b(?:use\\s+the\\s+code|(?:WeChat|Weixin)[^\\n]{0,80}?code)\\s*\\(\\s*" + TEMPLATE_CODE + "\\s*\\)",
                "\\(\\s*" + TEMPLATE_CODE + "\\s*\\)\\s+code\\s+to\\s+be\\s+used\\s+once\\b",
                "\\b(?:WeChat|Weixin)[^\\n]{0,80}?\\b(?:linking|verifying)\\s+mobile\\s+number\\s*\\(\\s*" + TEMPLATE_CODE + "\\s*\\)",
                "\\b(?:WeChat|Weixin)[^\\n]{0,80}?\\b(?:code|verification)\\b[^\\n]{0,80}?(?:\\bis(?:\\s*[:：])?|[:：])\\s*" + TEMPLATE_CODE,
                "\\b(?:authori[sz]e\\s+a\\s+login|Revolut)[^\\n]{0,80}?\\buse\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\bBest[äa]tigungscode\\b[^\\n]{0,100}?\\b(?:lautet|ist)\\s*" + TEMPLATE_CODE,
                "\\bSMS[-\\s]*Code\\b[^\\n]{0,140}?\\b(?:lautet|ist)\\s*" + TEMPLATE_CODE,
                "\\bOTP\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\b(?:verification|confirmation|security|login|single[-\\s]*use|one[-\\s]*time|"
                        + "authentication|authorization|activation|transfer|access|secret|recovery)"
                        + "\\s+(?:code|pin)\\b\\s*(?:is|:|：)?\\s*" + TEMPLATE_CODE,
                "\\b(?:verification|confirmation|security|authentication|authorization|activation|"
                        + "transfer|access|secret|recovery)\\s+(?:code|pin)\\b[^\\n]{0,100}?"
                        + "(?:is|:|：)\\s*" + TEMPLATE_CODE,
                "\\b" + KNOWN_BRANDS + "\\b[\\s\\S]{0,240}?\\bcode\\b\\s*(?:(?:is|:|：)\\s*)?" + TEMPLATE_CODE,
                "\\b" + KNOWN_BRANDS + "\\b[\\s\\S]{0,240}?\\bcode\\b[^\\n]{0,80}?"
                        + "(?:\\bis(?:\\s*[:：])?|[:：])\\s*" + TEMPLATE_CODE,
                "\\b(?:your|this|the)\\s+(?:one[-\\s]*time\\s+)?code\\b\\s*"
                        + "(?:is\\s*)?[:：]\\s*" + TEMPLATE_CODE + "[\\s\\S]{0,120}?\\b" + KNOWN_BRANDS + "\\b",
                TEMPLATE_CODE + "\\s+is\\s+your\\s+(?:[A-Za-z0-9&.'’/-]+\\s+){0,5}"
                        + "(?:one[-\\s]*time\\s+|single[-\\s]*use\\s+)?"
                        + "(?:login|verification|confirmation|security|authentication|authorization|account|"
                        + "sign[-\\s]*in)\\s+(?:code|number)\\b",
                TEMPLATE_CODE + "\\s+(?:is\\s+)?(?:your\\s+)?" + KNOWN_BRANDS + "(?:\\s+account)?\\s+code\\b",
                "\\b(?:enter|input|type|use)\\s+(?:the\\s+)?(?:verification|security|login|one[-\\s]*time)"
                        + "\\s+code\\b\\s*(?:is|:|：)?\\s*" + TEMPLATE_CODE,
                "\\b(?:confirm|approve|complete)\\s+(?:your\\s+)?(?:payment|transaction|transfer)"
                        + "[^\\n]{0,100}?\\b(?:using|with|enter)\\s+(?:the\\s+)?code\\b"
                        + "\\s*(?:is|:|：)?\\s*" + TEMPLATE_CODE,
                "\\b(?:authenticator|mobile\\s+authenticator)\\b[^\\n]{0,100}?"
                        + "\\buse\\s+code\\b\\s*(?:is|:|：|-)?\\s*" + TEMPLATE_CODE,
                "\\b(?:approve|confirm|verify)\\b[^\\n]{0,120}?\\bwith\\s+code\\b"
                        + "\\s*(?:is|:|：)?\\s*" + TEMPLATE_CODE,
                "\\byour\\s+(?:[A-Za-z0-9&.'’/-]+\\s+){0,3}code\\s+to\\s+"
                        + "(?:link|verify|confirm|log\\s*in|sign\\s*in|connect|register|reset|authori[sz]e|authenticate|complete|access)"
                        + "[^\\n]{0,80}?(?:\\bis(?:\\s*[:：])?|[:：])\\s*" + TEMPLATE_CODE,
                "\\b(?:verification|confirmation|security|login|sign[-\\s]*in|one[-\\s]*time|single[-\\s]*use)"
                        + "\\s+code\\b[\\s\\S]{0,160}?\\bhere\\s+is\\s+(?:your|the)\\s+(?:one[-\\s]*time\\s+|verification\\s+)?code\\b"
                        + "[^\\n]{0,120}?[.!?:：\\n]\\s*" + TEMPLATE_CODE,
                "\\b(?:use|enter)\\s+(?:the\\s+|this\\s+)?code\\s*(?:[:：]\\s*)?" + TEMPLATE_CODE + "\\s+to\\s+"
                        + "(?:log\\s*in|sign\\s*in|verify|confirm|continue)\\b",
                "\\benter\\s+LDs-\\s*" + TEMPLATE_CODE
        };
        List<Pattern> compiled = new ArrayList<>(specs.length);
        for (String spec : specs) compiled.add(Pattern.compile(spec, flags));
        return compiled;
    }

    private OtpParser() {}

    public static Result parse(String text) {
        if (text == null || text.isEmpty()) return Result.none();
        int leadingTrim = 0;
        while (leadingTrim < text.length() && text.charAt(leadingTrim) <= ' ') leadingTrim++;
        int trailingTrim = text.length();
        while (trailingTrim > leadingTrim && text.charAt(trailingTrim - 1) <= ' ') trailingTrim--;
        if (leadingTrim >= trailingTrim) return Result.none();

        int boundedEnd = Math.min(trailingTrim, leadingTrim + MAX_INPUT_LENGTH);
        String normalized = text.substring(leadingTrim, boundedEnd);
        List<Range> urls = ranges(URL, normalized);

        Result scored = parseWithScoring(normalized, leadingTrim, urls);
        if (scored.status() != Result.Status.NONE) return scored;

        Result explicit = parseWithExplicitTemplates(normalized, leadingTrim, urls);
        return explicit != null ? explicit : Result.none();
    }

    private static Result parseWithScoring(String normalized, int baseOffset, List<Range> urls) {
        List<Range> keywords = ranges(KEYWORD, normalized);
        if (keywords.isEmpty()) return Result.none();

        List<Range> dates = ranges(TIME_OR_DATE, normalized);
        List<Range> contacts = ranges(CONTACT_CONTEXT, normalized);
        List<Range> references = ranges(REFERENCE_CONTEXT, normalized);
        List<Range> distantExplicitCodes = ranges(DISTANT_EXPLICIT_CODE, normalized);

        Map<String, Candidate> unique = new LinkedHashMap<>();
        Matcher matcher = CANDIDATE.matcher(normalized);
        while (matcher.find()) {
            String raw = matcher.group(1);
            int rawStart = matcher.start(1);
            int rawEnd = matcher.end(1);
            boolean numericSegment = NUMERIC_SEGMENT.matcher(raw).matches();
            String code = numericSegment ? stripSeparators(raw) : raw;

            if (NON_OTP_ALPHANUMERIC.matcher(code).matches()) continue;
            boolean allDigits = isAllDigits(code);
            boolean hasDigit = hasDigit(code);
            boolean hasLetter = hasLetter(code);
            if (raw.contains("-") && !numericSegment) {
                if (!hasDigit || !hasLetter || hasLowercase(raw)) continue;
            } else if ((allDigits && (code.length() < 4 || code.length() > 8))
                    || (!allDigits && !(hasDigit && hasLetter))) {
                continue;
            }

            Range codeRange = new Range(rawStart, rawEnd - 1);
            Range closestKeyword = nearestRange(codeRange, keywords);
            if (closestKeyword == null) continue;
            int keywordDistance = distance(codeRange, closestKeyword);
            boolean followsKeyword = codeRange.start > closestKeyword.end;
            String context = slice(normalized, codeRange.start - 24, codeRange.end + 25);
            String localContext = slice(normalized, codeRange.start - 10, codeRange.end + 11);
            String preceding = slice(normalized, codeRange.start - 32, codeRange.start);

            int score = 25 + proximityScore(followsKeyword, keywordDistance);
            score += code.length() == 6 ? 15 : (code.length() >= 4 && code.length() <= 8 ? 8 : 5);
            if (hasDigit && hasLetter) score += 5;

            boolean hasLetterHyphenPrefix = rawStart >= 2
                    && Character.isLetter(normalized.charAt(rawStart - 2))
                    && normalized.charAt(rawStart - 1) == '-';
            if (hasLetterHyphenPrefix && keywordDistance <= 24) score += 10;

            if (keywordDistance > 24 && !distantExplicitCodes.isEmpty()) {
                Range nearestExplicit = nearestRange(codeRange, distantExplicitCodes);
                if (nearestExplicit != null && distance(codeRange, nearestExplicit) <= 64) {
                    score += 35;
                }
            }

            if (VALIDITY.matcher(context).find()) score += 5;
            if (SECRECY.matcher(context).find()) score += 8;
            if (AUTH_CONTEXT.matcher(context).find()) score += 5;

            if (MONEY_CONTEXT.matcher(localContext).find()
                    && !(followsKeyword && keywordDistance <= 4)) {
                score -= 70;
            }
            if (overlapsAny(codeRange, dates)) score -= 50;

            Range nearestContact = nearestRange(codeRange, contacts);
            if (nearestContact != null) {
                int contactDistance = distance(codeRange, nearestContact);
                boolean contactBefore = nearestContact.end < codeRange.start;
                if (contactDistance <= 24 && (contactBefore || keywordDistance > 12)) {
                    score -= 90;
                }
            }

            if (PRECEDING_NON_AUTH_LABEL.matcher(preceding).find()) {
                score -= 80;
            } else {
                Range nearestReference = nearestRange(codeRange, references);
                if (nearestReference != null) {
                    int refDistance = distance(codeRange, nearestReference);
                    boolean refBefore = nearestReference.end < codeRange.start;
                    if (refDistance <= 24 && (refBefore || keywordDistance > 12)) {
                        score -= 60;
                    }
                }
            }

            if (overlapsAny(codeRange, urls)) score -= 100;
            if (allSame(code)) score -= 20;

            Candidate candidate = new Candidate(
                    code, clamp(score), baseOffset + rawStart, baseOffset + rawEnd);
            String dedupeKey = code.toUpperCase(Locale.ROOT);
            Candidate previous = unique.get(dedupeKey);
            if (previous == null) {
                unique.put(dedupeKey, candidate);
            } else if (allDigits && candidate.score > previous.score) {
                unique.put(dedupeKey, candidate);
            }
        }

        List<Candidate> candidates = new ArrayList<>(unique.values());
        candidates.sort(Comparator.comparingInt((Candidate value) -> value.score).reversed());
        if (candidates.isEmpty() || candidates.get(0).score < 75) return Result.none();
        Candidate best = candidates.get(0);
        if (candidates.size() > 1) {
            Candidate second = candidates.get(1);
            if (second.score >= 75 && best.score - second.score < 15) {
                int count = 0;
                for (Candidate value : candidates) if (value.score >= 75) count++;
                return Result.ambiguous(count);
            }
        }
        return Result.success(
                best.code, best.score, extractValidityMinutes(normalized), best.start, best.end);
    }

    private static Result parseWithExplicitTemplates(
            String normalized, int baseOffset, List<Range> urls) {
        Map<String, Candidate> unique = new LinkedHashMap<>();
        for (Pattern template : EXPLICIT_TEMPLATES) {
            Matcher matcher = template.matcher(normalized);
            while (matcher.find()) {
                Candidate candidate = templateCandidate(matcher, normalized, baseOffset, urls);
                if (candidate == null) continue;
                String key = candidate.code.toUpperCase(Locale.ROOT);
                unique.putIfAbsent(key, candidate);
            }
        }
        if (unique.isEmpty()) return null;
        if (unique.size() > 1) return Result.ambiguous(unique.size());
        Candidate only = unique.values().iterator().next();
        return Result.success(
                only.code, 100, extractValidityMinutes(normalized), only.start, only.end);
    }

    private static Candidate templateCandidate(
            Matcher matcher, String normalized, int baseOffset, List<Range> urls) {
        String raw = null;
        int start = -1;
        int end = -1;
        try {
            if (matcher.start("gcode") >= 0) {
                raw = matcher.group("gcode");
                start = matcher.start("gcode");
                end = matcher.end("gcode");
            }
        } catch (IllegalArgumentException ignored) {}
        if (raw == null) {
            try {
                if (matcher.start("code") >= 0) {
                    raw = matcher.group("code");
                    start = matcher.start("code");
                    end = matcher.end("code");
                }
            } catch (IllegalArgumentException ignored) {}
        }
        if (raw == null || start < 0 || end <= start) return null;

        Range codeRange = new Range(start, end - 1);
        if (overlapsAny(codeRange, urls)) return null;

        String preceding = slice(normalized, start - 80, start);
        if (PRECEDING_NON_AUTH_LABEL.matcher(preceding).find()) return null;

        boolean numericSegment = NUMERIC_SEGMENT.matcher(raw).matches();
        if (raw.contains("-") && !numericSegment) {
            if (hasLowercase(raw) || !hasDigit(raw) || !hasLetter(raw)) return null;
        }
        String code = numericSegment ? stripSeparators(raw) : raw;
        if (NON_OTP_ALPHANUMERIC.matcher(code).matches()) return null;
        if (code.length() < 4 || code.length() > 10) return null;
        if (isAllLetters(code)) return null;
        if (isAllDigits(code) && (code.length() < 4 || code.length() > 8)) return null;
        return new Candidate(code, 100, baseOffset + start, baseOffset + end);
    }

    private static Integer extractValidityMinutes(String normalized) {
        Matcher validity = VALIDITY.matcher(normalized);
        if (!validity.find()) return null;
        try {
            return Integer.parseInt(validity.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int proximityScore(boolean follows, int distance) {
        if (follows) {
            if (distance <= 4) return 65;
            if (distance <= 12) return 55;
            if (distance <= 24) return 40;
        } else {
            if (distance <= 4) return 55;
            if (distance <= 12) return 45;
            if (distance <= 24) return 25;
        }
        return 0;
    }

    private static List<Range> ranges(Pattern pattern, String text) {
        List<Range> result = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) result.add(new Range(matcher.start(), matcher.end() - 1));
        return result;
    }

    private static Range nearestRange(Range target, List<Range> ranges) {
        Range best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Range range : ranges) {
            int d = distance(target, range);
            if (d < bestDist) {
                bestDist = d;
                best = range;
            }
        }
        return best;
    }

    private static int distance(Range left, Range right) {
        if (left.end < right.start) return right.start - left.end;
        if (right.end < left.start) return left.start - right.end;
        return 0;
    }

    private static boolean overlapsAny(Range target, List<Range> ranges) {
        for (Range range : ranges) {
            if (target.start <= range.end && range.start <= target.end) return true;
        }
        return false;
    }

    private static String slice(String value, int start, int endExclusive) {
        return value.substring(Math.max(0, start), Math.min(value.length(), endExclusive));
    }

    private static String stripSeparators(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '-' && c != ' ' && c != '\u00A0') out.append(c);
        }
        return out.toString();
    }

    private static boolean isAllDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return !value.isEmpty();
    }

    private static boolean isAllLetters(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isLetter(value.charAt(i))) return false;
        }
        return !value.isEmpty();
    }

    private static boolean hasDigit(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isDigit(value.charAt(i))) return true;
        }
        return false;
    }

    private static boolean hasLetter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isLetter(value.charAt(i))) return true;
        }
        return false;
    }

    private static boolean hasLowercase(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isLowerCase(value.charAt(i))) return true;
        }
        return false;
    }

    private static boolean allSame(String value) {
        for (int i = 1; i < value.length(); i++) {
            if (value.charAt(i) != value.charAt(0)) return false;
        }
        return true;
    }

    private static int clamp(int value) { return Math.max(0, Math.min(100, value)); }

    private static final class Range {
        final int start;
        final int end;
        Range(int start, int end) { this.start = start; this.end = end; }
    }

    private static final class Candidate {
        final String code;
        final int score;
        final int start;
        final int end;

        Candidate(String code, int score, int start, int end) {
            this.code = code;
            this.score = score;
            this.start = start;
            this.end = end;
        }
    }

    public static final class Result {
        public enum Status { SUCCESS, AMBIGUOUS, NONE }

        private final Status status;
        private final String code;
        private final int confidence;
        private final Integer validityMinutes;
        private final int candidateCount;
        private final int start;
        private final int end;

        private Result(Status status, String code, int confidence,
                Integer validityMinutes, int candidateCount, int start, int end) {
            this.status = status;
            this.code = code;
            this.confidence = confidence;
            this.validityMinutes = validityMinutes;
            this.candidateCount = candidateCount;
            this.start = start;
            this.end = end;
        }

        static Result success(String code, int confidence, Integer validityMinutes,
                int start, int end) {
            return new Result(Status.SUCCESS, code, confidence, validityMinutes, 1, start, end);
        }

        static Result ambiguous(int candidateCount) {
            return new Result(Status.AMBIGUOUS, null, 0, null, candidateCount, -1, -1);
        }

        static Result none() {
            return new Result(Status.NONE, null, 0, null, 0, -1, -1);
        }

        public Status status() { return status; }
        public String code() { return code; }
        public int confidence() { return confidence; }
        public Integer validityMinutes() { return validityMinutes; }
        public int candidateCount() { return candidateCount; }
        public int start() { return start; }
        public int end() { return end; }
    }
}
