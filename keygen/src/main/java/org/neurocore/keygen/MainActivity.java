package org.neurocore.keygen;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Date;

import javax.security.auth.x500.X500Principal;

public class MainActivity extends Activity {
    private static final int CREATE_FILE_REQUEST = 4107;
    private EditText passwordInput;
    private EditText aliasInput;
    private TextView status;
    private TextView base64Output;
    private byte[] generatedStore;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("NeuroCore Key Generator");
        title.setTextSize(24);
        root.addView(title);

        TextView explanation = new TextView(this);
        explanation.setText("Создаёт экспортируемый RSA-ключ и контейнер PKCS#12 для подписи релизов NeuroCore. Закрытый ключ создаётся на этом устройстве. Android Keystore не используется.");
        explanation.setTextSize(15);
        add(root, explanation);

        aliasInput = new EditText(this);
        aliasInput.setSingleLine(true);
        aliasInput.setText("neurocore");
        aliasInput.setHint("Псевдоним ключа");
        add(root, aliasInput);

        passwordInput = new EditText(this);
        passwordInput.setSingleLine(true);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setHint("Пароль хранилища (не менее 12 символов)");
        add(root, passwordInput);

        TextView warning = new TextView(this);
        warning.setText("Запомни пароль и сохрани резервную копию .p12. Потеря файла или пароля может лишить возможности выпускать обновления, совместимые с уже установленной версией. Не отправляй ключ и пароль в чат.");
        add(root, warning);

        Button generate = new Button(this);
        generate.setText("Создать ключ и файл .p12");
        root.addView(generate);

        Button copy = new Button(this);
        copy.setText("Скопировать Base64");
        copy.setEnabled(false);
        root.addView(copy);

        Button save = new Button(this);
        save.setText("Сохранить файл .p12");
        save.setEnabled(false);
        root.addView(save);

        status = new TextView(this);
        status.setText("Ключ ещё не создан.");
        add(root, status);

        base64Output = new TextView(this);
        base64Output.setTextIsSelectable(true);
        base64Output.setTextSize(11);
        add(root, base64Output);

        generate.setOnClickListener(v -> {
            String password = passwordInput.getText().toString();
            String alias = aliasInput.getText().toString().trim();
            if (password.length() < 12) {
                passwordInput.setError("Используй не менее 12 символов");
                return;
            }
            if (alias.isEmpty()) {
                aliasInput.setError("Укажи псевдоним");
                return;
            }
            generate.setEnabled(false);
            copy.setEnabled(false);
            save.setEnabled(false);
            status.setText("Создаю RSA 2048 и PKCS#12…");
            base64Output.setText("");
            new Thread(() -> {
                try {
                    byte[] data = createPkcs12(alias, password.toCharArray());
                    runOnUiThread(() -> {
                        generatedStore = data;
                        base64Output.setText(Base64.getEncoder().encodeToString(data));
                        status.setText("Готово. Размер контейнера: " + data.length + " байт. Сохрани .p12 и скопируй Base64 в GitHub Secret.");
                        generate.setEnabled(true);
                        copy.setEnabled(true);
                        save.setEnabled(true);
                    });
                } catch (Throwable e) {
                    String message = e.getMessage();
                    if (message == null || message.trim().isEmpty()) {
                        message = "Нет дополнительного описания. Проверь совместимость криптографического провайдера.";
                    }
                    final String errorText = e.getClass().getSimpleName() + ": " + message;
                    runOnUiThread(() -> {
                        status.setText("Не удалось создать ключ. Причина: " + errorText);
                        generate.setEnabled(true);
                        copy.setEnabled(false);
                        save.setEnabled(false);
                    });
                }
            }, "NeuroCore-KeyGen").start();
        });

        copy.setOnClickListener(v -> {
            if (generatedStore == null) return;
            String value = Base64.getEncoder().encodeToString(generatedStore);
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("NeuroCore PKCS12 Base64", value));
            Toast.makeText(this, "Base64 скопирован. Не отправляй его посторонним.", Toast.LENGTH_LONG).show();
        });

        save.setOnClickListener(v -> {
            if (generatedStore == null) return;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/x-pkcs12");
            intent.putExtra(Intent.EXTRA_TITLE, "neurocore-release.p12");
            startActivityForResult(intent, CREATE_FILE_REQUEST);
        });

        setContentView(scroll);
    }

    private byte[] createPkcs12(String alias, char[] password) throws Exception {
        // Use the bundled provider directly. Android may already register an incompatible provider named BC.
        BouncyCastleProvider bcProvider = new BouncyCastleProvider();

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048, new SecureRandom());
        KeyPair pair = generator.generateKeyPair();

        long now = System.currentTimeMillis();
        Date notBefore = new Date(now - 60_000L);
        Date notAfter = new Date(now + 10000L * 24L * 60L * 60L * 1000L);
        BigInteger serial = new BigInteger(160, new SecureRandom()).abs().add(BigInteger.ONE);
        X500Name subject = new X500Name("CN=NeuroCore Release, OU=Android, O=NeuroCore, C=US");

        JcaX509v3CertificateBuilder certificateBuilder =
                new JcaX509v3CertificateBuilder(subject, serial, notBefore, notAfter, subject, pair.getPublic());
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(bcProvider)
                .build(pair.getPrivate());
        X509CertificateHolder holder = certificateBuilder.build(signer);
        X509Certificate certificate = new JcaX509CertificateConverter()
                .setProvider(bcProvider)
                .getCertificate(holder);
        certificate.verify(pair.getPublic());

        KeyStore store = KeyStore.getInstance("PKCS12", bcProvider);
        store.load(null, password);
        store.setKeyEntry(alias, pair.getPrivate(), password, new java.security.cert.Certificate[]{certificate});

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        store.store(output, password);
        return output.toByteArray();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CREATE_FILE_REQUEST && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                if (output == null) throw new IllegalStateException("Не удалось открыть файл");
                output.write(generatedStore);
                status.setText("Файл neurocore-release.p12 сохранён. Теперь скопиру Base64 в GitHub Secret.");
            } catch (Exception e) {
                status.setText("Ошибка сохранения: " + String.valueOf(e.getMessage()));
            }
        }
    }

    private void add(LinearLayout root, TextView view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        root.addView(view, params);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
