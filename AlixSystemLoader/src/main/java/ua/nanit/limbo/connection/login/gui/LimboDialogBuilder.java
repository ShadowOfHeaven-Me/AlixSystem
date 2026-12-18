package ua.nanit.limbo.connection.login.gui;

import alix.common.data.LoginType;
import alix.common.data.PersistentUserData;
import alix.common.data.security.email.EmailHandler;
import alix.common.data.security.password.Password;
import alix.common.messages.Messages;
import alix.common.packets.message.MessageWrapper;
import alix.common.utils.AlixCommonUtils;
import alix.common.utils.formatter.AlixFormatter;
import com.github.retrooper.packetevents.protocol.chat.clickevent.CustomClickEvent;
import com.github.retrooper.packetevents.protocol.chat.clickevent.OpenUrlClickEvent;
import com.github.retrooper.packetevents.protocol.dialog.CommonDialogData;
import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.DialogAction;
import com.github.retrooper.packetevents.protocol.dialog.MultiActionDialog;
import com.github.retrooper.packetevents.protocol.dialog.action.Action;
import com.github.retrooper.packetevents.protocol.dialog.action.DynamicCustomAction;
import com.github.retrooper.packetevents.protocol.dialog.action.StaticAction;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessage;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessageDialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.github.retrooper.packetevents.protocol.dialog.button.CommonButtonData;
import com.github.retrooper.packetevents.protocol.dialog.input.Input;
import com.github.retrooper.packetevents.protocol.dialog.input.TextInputControl;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import net.kyori.adventure.text.Component;
import ua.nanit.limbo.connection.ClientConnection;
import ua.nanit.limbo.connection.login.LoginState;
import ua.nanit.limbo.connection.login.packets.SoundPackets;
import ua.nanit.limbo.connection.pipeline.PacketDuplexHandler;
import ua.nanit.limbo.protocol.packets.play.dialog.PacketPlayInCustomClickAction;
import ua.nanit.limbo.protocol.packets.play.dialog.PacketPlayOutShowDialog;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static ua.nanit.limbo.connection.login.gui.LimboAuthBuilder.leaveFeedbackKickPacket;

/**
 * Dialog-based login/registration UI for Minecraft 1.21.6+ clients.
 * Uses {@link DynamicCustomAction} / {@link CustomClickEvent} so inputs never go through
 * chat commands or command-tree declarations.
 */
public final class LimboDialogBuilder implements LimboGUI {

    private static final int BODY_WIDTH = 250;
    private static final int INPUT_WIDTH = 200;
    private static final int BUTTON_WIDTH = 150;

    private static final String
            KEY_PASSWORD = "alix_password",
            KEY_PASSWORD_REPEAT = "alix_password_repeat",
            KEY_EMAIL = "alix_email",
            KEY_CODE = "alix_code";

    private static final ResourceLocation
            ACTION_LOGIN = new ResourceLocation("alix", "login"),
            ACTION_REGISTER = new ResourceLocation("alix", "register"),
            ACTION_VERIFY_EMAIL = new ResourceLocation("alix", "verify_email"),
            ACTION_TERMS_ACCEPT = new ResourceLocation("alix", "terms_accept"),
            ACTION_TERMS_DECLINE = new ResourceLocation("alix", "terms_decline"),
            ACTION_RECOVER = new ResourceLocation("alix", "recover"),
            ACTION_RECOVER_EMAIL = new ResourceLocation("alix", "recover_email"),
            ACTION_RECOVER_PASSKEY = new ResourceLocation("alix", "recover_passkey"),
            ACTION_RECOVER_SUBMIT_EMAIL = new ResourceLocation("alix", "recover_submit_email"),
            ACTION_RECOVER_SUBMIT_CODE = new ResourceLocation("alix", "recover_submit_code"),
            ACTION_GO_BACK = new ResourceLocation("alix", "go_back"),
            ACTION_LEAVE = new ResourceLocation("alix", "leave");

    private enum Screen {
        NORMAL,
        RECOVERY_CHOICE,
        RECOVERY_EMAIL,
        RECOVERY_CODE
    }

    private final ClientConnection connection;
    private final PacketDuplexHandler duplexHandler;
    private final PersistentUserData data;
    private final LoginState loginState;
    private Screen screen = Screen.NORMAL;

    public LimboDialogBuilder(ClientConnection connection, PersistentUserData data, LoginState loginState) {
        this.connection = connection;
        this.duplexHandler = connection.getDuplexHandler();
        this.data = data;
        this.loginState = loginState;
    }

    @Override
    public void select(int slot) {
    }

    @Override
    public void onCloseAttempt() {
        this.show();
    }

    @Override
    public void show() {
        this.showWithError(null);
    }

    public void showError(String error) {
        this.showWithError(error);
    }

    public void openRecovery() {
        boolean canEmail = this.data != null && this.data.canUseEmailRecovery();
        boolean canPasskey = this.data != null && this.data.canUsePasskeyRecovery();

        if (canEmail && canPasskey) {
            this.screen = Screen.RECOVERY_CHOICE;
            this.show();
        } else if (canEmail) {
            this.openRecoveryEmail();
        } else if (canPasskey) {
            this.loginState.handleRecoveryPasskeyCommand();
        } else {
            this.show();
        }
    }

    public void openRecoveryEmail() {
        this.screen = Screen.RECOVERY_EMAIL;
        this.show();
    }

    public void openRecoveryCode() {
        this.screen = Screen.RECOVERY_CODE;
        this.show();
    }

    private void showWithError(String error) {
        Dialog dialog = switch (this.screen) {
            case RECOVERY_CHOICE -> this.buildRecoveryChoiceDialog(error);
            case RECOVERY_EMAIL -> this.buildRecoveryEmailDialog(error);
            case RECOVERY_CODE -> this.buildRecoveryCodeDialog(error);
            case NORMAL -> this.buildNormalDialog(error);
        };
        this.duplexHandler.writeAndFlush(PacketPlayOutShowDialog.of(dialog));
    }

    private Dialog buildNormalDialog(String error) {
        if (this.loginState.isTermsGateBlocking()) {
            return this.buildTermsDialog();
        }
        if (this.loginState.isEmailRegisterGateBlocking()) {
            return this.buildEmailVerifyDialog(error);
        }
        if (this.loginState.isRegistered) {
            return this.buildLoginDialog(error);
        }
        return this.buildRegisterDialog(error);
    }

    private Dialog buildTermsDialog() {
        List<DialogBody> body = new ArrayList<>(2);
        body.add(plainBody(Messages.get("terms-required-explanation")));
        if (!LoginState.termsUrl.isEmpty()) {
            body.add(plainBody("&7" + LoginState.termsUrl));
        }

        List<ActionButton> actions = new ArrayList<>(3);
        if (isValidHttpUrl(LoginState.termsUrl)) {
            actions.add(new ActionButton(
                    buttonData(Messages.get("dialog-terms-open")),
                    new StaticAction(new OpenUrlClickEvent(LoginState.termsUrl))
            ));
        }
        actions.add(customButton(Messages.get("dialog-terms-accept"), ACTION_TERMS_ACCEPT));
        actions.add(customButton(Messages.get("dialog-terms-decline"), ACTION_TERMS_DECLINE));

        // NONE keeps the dialog open when clicking the Open Terms URL button (which sends no server packet)
        CommonDialogData common = new CommonDialogData(
                parse(Messages.get("dialog-terms-title")),
                null,
                false,
                false,
                DialogAction.NONE,
                body,
                List.of()
        );
        return new MultiActionDialog(common, actions, null, actions.size() == 2 ? 2 : 1);
    }

    private Dialog buildLoginDialog(String error) {
        String bodyKey = this.loginState.isSecondarySameType() ? "dialog-login-secondary-body" : "dialog-login-body";
        List<DialogBody> body = buildBody(Messages.get(bodyKey), error);
        List<Input> inputs = List.of(textInput(KEY_PASSWORD, Messages.get("bedrock-login-above-input"), Password.MAX_PASSWORD_LEN));

        List<ActionButton> actions = new ArrayList<>(3);
        actions.add(dynamicButton(Messages.get("gui-confirm"), ACTION_LOGIN));
        if (this.data != null && this.data.canUseAnyRecovery()) {
            actions.add(customButton(Messages.get("gui-recover-account"), ACTION_RECOVER));
        }
        actions.add(customButton(Messages.get("gui-leave"), ACTION_LEAVE));

        return formDialog(Messages.get("gui-title-login"), body, inputs, actions);
    }

    private Dialog buildRegisterDialog(String error) {
        List<DialogBody> body = buildBody(Messages.get("dialog-register-body"), error);
        List<Input> inputs = new ArrayList<>(3);
        inputs.add(textInput(KEY_PASSWORD, Messages.get("bedrock-register-above-input"), Password.MAX_PASSWORD_LEN));
        if (LoginState.requirePasswordRepeatInRegister) {
            inputs.add(textInput(KEY_PASSWORD_REPEAT, Messages.get("bedrock-register-above-input-repeat"), Password.MAX_PASSWORD_LEN));
        }
        if (LoginState.requireEmailInRegister) {
            inputs.add(textInput(KEY_EMAIL, Messages.get("commands-register-email-arg"), 128));
        }

        List<ActionButton> actions = List.of(
                dynamicButton(Messages.get("gui-confirm"), ACTION_REGISTER),
                customButton(Messages.get("gui-leave"), ACTION_LEAVE)
        );
        return formDialog(Messages.get("gui-title-register"), body, inputs, actions);
    }

    private Dialog buildEmailVerifyDialog(String error) {
        String email = this.loginState.getPendingRegisterEmail();
        List<DialogBody> body = buildBody(Messages.get("dialog-email-verify-body", email != null ? email : ""), error);
        List<Input> inputs = List.of(textInput(KEY_CODE, Messages.get("commands-verifyemail-code-arg"), 32));
        List<ActionButton> actions = List.of(
                dynamicButton(Messages.get("gui-confirm"), ACTION_VERIFY_EMAIL),
                customButton(Messages.get("gui-leave"), ACTION_LEAVE)
        );
        return formDialog(Messages.get("dialog-email-verify-title"), body, inputs, actions);
    }

    private Dialog buildRecoveryChoiceDialog(String error) {
        List<DialogBody> body = buildBody(Messages.get("dialog-recovery-choice-body"), error);
        List<ActionButton> actions = List.of(
                customButton(Messages.get("gui-recovery-choice-email"), ACTION_RECOVER_EMAIL),
                customButton(Messages.get("gui-recovery-choice-passkey"), ACTION_RECOVER_PASSKEY),
                customButton(Messages.get("gui-go-back"), ACTION_GO_BACK)
        );
        return formDialog(Messages.get("gui-title-recovery-choice"), body, List.of(), actions);
    }

    private Dialog buildRecoveryEmailDialog(String error) {
        List<DialogBody> body = buildBody(Messages.get("dialog-recovery-email-body"), error);
        List<Input> inputs = List.of(textInput(KEY_EMAIL, Messages.get("commands-recovery-email-arg"), 128));
        List<ActionButton> actions = List.of(
                dynamicButton(Messages.get("gui-confirm"), ACTION_RECOVER_SUBMIT_EMAIL),
                customButton(Messages.get("gui-go-back"), ACTION_GO_BACK)
        );
        return formDialog(Messages.get("email-recovery-anvil-email-title"), body, inputs, actions);
    }

    private Dialog buildRecoveryCodeDialog(String error) {
        List<DialogBody> body = buildBody(Messages.get("dialog-recovery-code-body"), error);
        List<Input> inputs = List.of(textInput(KEY_CODE, Messages.get("commands-verifyemail-code-arg"), 32));
        List<ActionButton> actions = List.of(
                dynamicButton(Messages.get("gui-confirm"), ACTION_RECOVER_SUBMIT_CODE),
                customButton(Messages.get("gui-go-back"), ACTION_GO_BACK)
        );
        return formDialog(Messages.get("email-recovery-anvil-code-title"), body, inputs, actions);
    }

    public void handleClick(PacketPlayInCustomClickAction packet) {
        ResourceLocation id = packet.wrapper().getId();
        var payload = packet.wrapper().getPayload();

        if (id.equals(ACTION_LEAVE)) {
            this.connection.sendPacketAndClose(leaveFeedbackKickPacket);
            return;
        }

        if (id.equals(ACTION_GO_BACK)) {
            this.screen = Screen.NORMAL;
            this.show();
            return;
        }

        if (id.equals(ACTION_TERMS_ACCEPT)) {
            if (this.loginState.isTermsGateBlocking()) {
                this.loginState.acceptTerms();
            } else {
                this.show();
            }
            return;
        }

        if (id.equals(ACTION_TERMS_DECLINE)) {
            if (this.loginState.isTermsGateBlocking()) {
                this.loginState.declineTerms();
            }
            return;
        }

        if (id.equals(ACTION_RECOVER)) {
            if (this.loginState.isRegistered && this.data != null && this.data.canUseAnyRecovery()) {
                this.openRecovery();
            }
            return;
        }

        if (id.equals(ACTION_RECOVER_EMAIL)) {
            if (this.loginState.isRegistered && this.data != null && this.data.canUseEmailRecovery()) {
                this.openRecoveryEmail();
            }
            return;
        }

        if (id.equals(ACTION_RECOVER_PASSKEY)) {
            if (this.loginState.isRegistered && this.data != null && this.data.canUsePasskeyRecovery()) {
                this.loginState.handleRecoveryPasskeyCommand();
            }
            return;
        }

        if (id.equals(ACTION_RECOVER_SUBMIT_EMAIL)) {
            this.handleRecoveryEmailSubmit(readInput(payload, KEY_EMAIL).trim());
            return;
        }

        if (id.equals(ACTION_RECOVER_SUBMIT_CODE)) {
            this.handleRecoveryCodeSubmit(readInput(payload, KEY_CODE).trim());
            return;
        }

        if (id.equals(ACTION_VERIFY_EMAIL)) {
            if (!this.loginState.isEmailRegisterGateBlocking()) {
                this.show();
                return;
            }
            this.handleEmailVerifySubmit(readInput(payload, KEY_CODE).trim());
            return;
        }

        if (id.equals(ACTION_LOGIN)) {
            if (!this.loginState.isRegistered) {
                this.show();
                return;
            }
            this.handleLoginSubmit(readInput(payload, KEY_PASSWORD));
            return;
        }

        if (id.equals(ACTION_REGISTER)) {
            if (this.loginState.isRegistered || this.loginState.isTermsGateBlocking() || this.loginState.isEmailRegisterGateBlocking()) {
                this.show();
                return;
            }
            String password = readInput(payload, KEY_PASSWORD);
            String repeat = LoginState.requirePasswordRepeatInRegister ? readInput(payload, KEY_PASSWORD_REPEAT) : null;
            String email = LoginState.requireEmailInRegister ? readInput(payload, KEY_EMAIL).trim() : null;
            this.handleRegisterSubmit(password, repeat, email);
        }
    }

    private void handleLoginSubmit(String password) {
        if (password.isEmpty()) {
            this.showWithError(Messages.get("format-login"));
            return;
        }
        if (this.loginState.isPasswordCorrect(password)) {
            this.loginState.tryLogIn();
            return;
        }
        if (this.loginState.onIncorrectPassword()) {
            this.showWithError(Messages.get("incorrect-password"));
        }
    }

    private void handleRegisterSubmit(String password, String repeat, String email) {
        if (LoginState.requirePasswordRepeatInRegister && !password.equals(repeat)) {
            this.duplexHandler.write(SoundPackets.VILLAGER_NO);
            this.duplexHandler.writeAndFlush(LoginState.registerPasswordsDoNotMatchMessagePacket);
            this.showWithError(Messages.get("commands-register-passwords-do-not-match"));
            return;
        }

        if (LoginState.requireEmailInRegister) {
            if (!EmailHandler.isValidEmail(email)) {
                this.duplexHandler.write(SoundPackets.VILLAGER_NO);
                String msg = Messages.get("verify-mail.invalid-email");
                this.loginState.writeMessage(AlixFormatter.appendPrefix(msg));
                this.showWithError(msg);
                return;
            }
            AlixCommonUtils.getPasswordInvalidityReasonAsync(password, LoginType.DIALOG, reason -> this.loginState.runOnEventLoop(() -> {
                if (reason != null) {
                    this.duplexHandler.write(SoundPackets.VILLAGER_NO);
                    this.loginState.writeMessage(reason);
                    this.duplexHandler.flush();
                    this.showWithError(reason);
                    return;
                }
                this.loginState.startEmailRegistration(password, email);
            }));
            return;
        }

        this.loginState.registerIfValid(password, LoginType.DIALOG, AlixCommonUtils.EMPTY_CONSUMER, this::showWithError);
    }

    private void handleEmailVerifySubmit(String code) {
        Boolean verified = this.loginState.verifyEmailCode(code);
        if (verified == null || verified) {
            return;
        }
        this.duplexHandler.write(SoundPackets.VILLAGER_NO);
        this.showWithError(Messages.get("verify-mail.code-mismatch"));
    }

    private void handleRecoveryEmailSubmit(String email) {
        if (this.data != null && this.data.canUseEmailRecovery()) {
            String registeredEmail = this.data.getEmail().email();
            if (email.equalsIgnoreCase(registeredEmail)) {
                EmailHandler.sendRecoveryMail(this.connection, email, (conn, msg) -> this.loginState.writeMessage(msg));
                this.duplexHandler.flush();
                this.openRecoveryCode();
                return;
            }
        }
        if (this.loginState.registerInvalidRecoveryEmailAttempt()) {
            return;
        }
        String err = Messages.get("email-recovery-invalid-email");
        this.duplexHandler.write(SoundPackets.VILLAGER_NO);
        this.loginState.writeMessage(AlixFormatter.appendPrefix(err));
        this.duplexHandler.flush();
        this.showWithError(err);
    }

    private void handleRecoveryCodeSubmit(String code) {
        if (EmailHandler.verifyRecoveryCode(this.connection, code)) {
            this.loginState.writeMessage(Messages.getWithPrefix("recovery-general-success"));
            this.loginState.tryLogIn();
            return;
        }
        if (this.loginState.registerInvalidRecoveryCodeAttempt()) {
            return;
        }
        String err = Messages.get("email-recovery-code-invalid");
        this.duplexHandler.write(SoundPackets.VILLAGER_NO);
        this.loginState.writeMessage(AlixFormatter.appendPrefix(err));
        this.duplexHandler.flush();
        this.showWithError(err);
    }

    private static Dialog formDialog(String title, List<DialogBody> body, List<Input> inputs, List<ActionButton> actions) {
        CommonDialogData common = new CommonDialogData(
                parse(title),
                null,
                false,
                false,
                DialogAction.WAIT_FOR_RESPONSE,
                body,
                inputs
        );
        return new MultiActionDialog(common, actions, null, actions.size() == 2 ? 2 : 1);
    }

    private static List<DialogBody> buildBody(String mainText, String error) {
        if (error == null || error.isEmpty()) {
            return List.of(plainBody(mainText));
        }
        return List.of(plainBody(mainText), plainBody("&c" + error));
    }

    private static DialogBody plainBody(String text) {
        String normalized = text == null ? "" : text.replace(" -nl ", "\n");
        return new PlainMessageDialogBody(new PlainMessage(parse(normalized), BODY_WIDTH));
    }

    private static Input textInput(String key, String label, int maxLength) {
        return new Input(key, new TextInputControl(INPUT_WIDTH, parse(label), true, "", maxLength, null));
    }

    private static ActionButton dynamicButton(String label, ResourceLocation id) {
        return new ActionButton(buttonData(label), new DynamicCustomAction(id, null));
    }

    private static ActionButton customButton(String label, ResourceLocation id) {
        Action action = new StaticAction(new CustomClickEvent(id, null));
        return new ActionButton(buttonData(label), action);
    }

    private static CommonButtonData buttonData(String label) {
        return new CommonButtonData(parse(label), null, BUTTON_WIDTH);
    }

    private static Component parse(String text) {
        return MessageWrapper.parseLegacy(AlixFormatter.translateColors(text));
    }

    private static String readInput(com.github.retrooper.packetevents.protocol.nbt.NBT payload, String key) {
        if (!(payload instanceof NBTCompound compound)) {
            return "";
        }
        return compound.getStringTagValueOrDefault(key, "");
    }

    private static boolean isValidHttpUrl(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            String scheme = URI.create(url).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
