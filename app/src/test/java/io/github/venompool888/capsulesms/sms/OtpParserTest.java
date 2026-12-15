package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class OtpParserTest {
    @Test public void parsesChineseOtpAndValidity() {
        OtpParser.Result result = OtpParser.parse("您的验证码为 482913，5 分钟内有效");
        assertEquals(OtpParser.Result.Status.SUCCESS, result.status());
        assertEquals("482913", result.code());
        assertEquals(Integer.valueOf(5), result.validityMinutes());
    }

    @Test public void parsesCodeFromCurrentMessage() {
        OtpParser.Result result = OtpParser.parse(
                "【清枫北京科技】您的验证码：7431，如非本人操作，请忽略本短信！");
        assertEquals(OtpParser.Result.Status.SUCCESS, result.status());
        assertEquals("7431", result.code());
    }

    @Test public void parsesCodeBeforeKeyword() {
        assertEquals("482913", OtpParser.parse(
                "482913 是您的登录验证码，请勿向他人泄露").code());
    }

    @Test public void parsesEnglishAndMixedCodes() {
        assertEquals("3812", OtpParser.parse("Your verification code is 3812").code());
        assertEquals("A7K29Q", OtpParser.parse(
                "Your verification code is A7K29Q. Do not share this code.").code());
    }

    @Test public void parsesWeChatNotificationSamples() {
        assertEquals("470236", OtpParser.parse(
                "[WeChat] Verification code: 470236. The code is only used for removing restrictions.")
                .code());
        assertEquals("660306", OtpParser.parse(
                "【腾讯科技】你正在登录微信，验证码 660306。转发可能导致账号被盗。")
                .code());
    }

    @Test public void rejectsAmountWithoutOtpMeaning() {
        OtpParser.Result result = OtpParser.parse("您尾号 1234 的账户支出 88.50 元");
        assertEquals(OtpParser.Result.Status.NONE, result.status());
        assertNull(result.code());
    }

    @Test public void selectsCodeNearestKeyword() {
        assertEquals("905771", OtpParser.parse(
                "尾号 1234 的账户验证码为 905771，请勿告诉他人").code());
    }

    @Test public void rejectsOrderAndCarrierMessages() {
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("订单 20260809123456 已发货").status());
        assertEquals(OtpParser.Result.Status.NONE, OtpParser.parse(
                "【订购提醒】您已成功开通套餐，编号 25JS205838，2026-08-09 生效").status());
    }

    @Test public void rejectsServiceNumberNearSafetyReminder() {
        assertEquals(OtpParser.Result.Status.NONE, OtpParser.parse(
                "请勿向任何人提供验证码，如有疑问请拨打客服热线 10086").status());
    }

    @Test public void rejectsLongPhoneNumberEvenNearKeyword() {
        assertEquals(OtpParser.Result.Status.NONE, OtpParser.parse(
                "验证码有问题请联系客服 15995625775").status());
    }

    @Test public void rejectsAmbiguousCandidates() {
        OtpParser.Result result = OtpParser.parse("验证码 123456 或 654321，请勿泄露");
        assertEquals(OtpParser.Result.Status.AMBIGUOUS, result.status());
        assertNull(result.code());
    }

    @Test public void rejectsOtpWarningWithNoCode() {
        assertEquals(OtpParser.Result.Status.NONE, OtpParser.parse(
                "警方提醒：不要向陌生人泄露验证码或开启屏幕共享").status());
    }

    @Test public void parsesOtpFollowedByHotlineWithoutFalseNegative() {
        String text = "您的验证码为123456，如有疑问请拨打客服热线95588";
        OtpParser.Result result = OtpParser.parse(text);
        assertEquals(OtpParser.Result.Status.SUCCESS, result.status());
        assertEquals("123456", result.code());
        assertEquals("123456", text.substring(result.start(), result.end()));
    }

    @Test public void parsesOtpNearMoneyAmountWhenDirectlyFollowingKeyword() {
        String text = "支付金额 500元，验证码：884210，请勿泄露";
        OtpParser.Result result = OtpParser.parse(text);
        assertEquals(OtpParser.Result.Status.SUCCESS, result.status());
        assertEquals("884210", result.code());
        assertEquals("884210", text.substring(result.start(), result.end()));

        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Payment $4567 received, thank you").status());
    }

    @Test public void parsesRussianTraditionalChineseAndGermanOtps() {
        OtpParser.Result ru = OtpParser.parse(
                "Код подтверждения: 482910. Действует 5 минут. Никому не сообщайте.");
        assertEquals(OtpParser.Result.Status.SUCCESS, ru.status());
        assertEquals("482910", ru.code());
        assertEquals(Integer.valueOf(5), ru.validityMinutes());

        OtpParser.Result zhTw = OtpParser.parse(
                "【銀行】您的驗證碼為 619284，5 分鐘內有效，請勿洩露");
        assertEquals(OtpParser.Result.Status.SUCCESS, zhTw.status());
        assertEquals("619284", zhTw.code());
        assertEquals(Integer.valueOf(5), zhTw.validityMinutes());

        OtpParser.Result de = OtpParser.parse(
                "Ihr Bestätigungscode lautet 512839. Bitte nicht weitergeben.");
        assertEquals(OtpParser.Result.Status.SUCCESS, de.status());
        assertEquals("512839", de.code());
    }

    @Test public void parsesPinSignInAccessActivationAndRecoveryCodes() {
        assertEquals("847291", OtpParser.parse("Your sign-in code is 847291").code());
        assertEquals("492018", OtpParser.parse("Your activation code is 492018").code());
        assertEquals("771829", OtpParser.parse("Your recovery code: 771829").code());
        assertEquals("310592", OtpParser.parse("Your access code is 310592").code());
        assertEquals("5928", OtpParser.parse("Your temporary PIN is 5928").code());
    }

    @Test public void parsesHyphenatedSpacedAndBrandTemplatesWithExactSpans() {
        String wa = "【WhatsApp】您的验证码是 123-456";
        OtpParser.Result waResult = OtpParser.parse(wa);
        assertEquals(OtpParser.Result.Status.SUCCESS, waResult.status());
        assertEquals("123456", waResult.code());
        assertEquals("123-456", wa.substring(waResult.start(), waResult.end()));

        String apple = "Your Apple verification code is 123 456.";
        OtpParser.Result appleResult = OtpParser.parse(apple);
        assertEquals(OtpParser.Result.Status.SUCCESS, appleResult.status());
        assertEquals("123456", appleResult.code());
        assertEquals("123 456", apple.substring(appleResult.start(), appleResult.end()));

        String revolut = "Your Revolut login code is A1B-2C3";
        OtpParser.Result revResult = OtpParser.parse(revolut);
        assertEquals(OtpParser.Result.Status.SUCCESS, revResult.status());
        assertEquals("A1B-2C3", revResult.code());
        assertEquals("A1B-2C3", revolut.substring(revResult.start(), revResult.end()));

        String google = "G-654321 is your Google verification code.";
        OtpParser.Result googleResult = OtpParser.parse(google);
        assertEquals(OtpParser.Result.Status.SUCCESS, googleResult.status());
        assertEquals("654321", googleResult.code());
        assertEquals("654321", google.substring(googleResult.start(), googleResult.end()));

        assertEquals("91827", OtpParser.parse("Telegram code: 91827").code());
        assertEquals("482910", OtpParser.parse(
                "[WeChat] Use the code (482910) to verify your account").code());
    }

    @Test public void rejectsShopPromoCodesAndCaseInsensitiveNonOtpUnits() {
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Shop our sale! Use code SAVE2026").status());
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Your code arrives at 10AM").status());
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Verification code uses 100MB").status());
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("OTP on your 1ST login").status());
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Error code 5004 occurred").status());
        assertEquals(OtpParser.Result.Status.NONE,
                OtpParser.parse("Your card ending 4829 was billed $100").status());
    }

    @Test public void returnsExactSpanAccountingForLeadingWhitespaceAndRepeatedDigits() {
        String padded = "   您的验证码为 482913";
        OtpParser.Result paddedResult = OtpParser.parse(padded);
        assertEquals(OtpParser.Result.Status.SUCCESS, paddedResult.status());
        assertEquals("482913", padded.substring(paddedResult.start(), paddedResult.end()));

        String repeated = "尾号 482913 的账户验证码为 482913，请勿泄露";
        OtpParser.Result repeatedResult = OtpParser.parse(repeated);
        assertEquals(OtpParser.Result.Status.SUCCESS, repeatedResult.status());
        assertEquals("482913", repeatedResult.code());
        assertEquals(repeated.lastIndexOf("482913"), repeatedResult.start());
        assertEquals("482913", repeated.substring(repeatedResult.start(), repeatedResult.end()));
    }
}
