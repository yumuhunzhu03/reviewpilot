package com.yumu.reviewpilot.config;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
class SecretRedactorTest {
    @Test void masksUnquotedShellDockerAndYamlValuesIncludingWhitespaceAndEscapedQuotes(){
        String secret="SYNTHETIC"+"ONLY"+"PASSWORD";
        String text="+export DB_PASSWORD="+secret+"\n"
                +"+ENV API_KEY "+secret+"\n"
                +"+ENV WEBHOOK_SECRET="+secret+"\n"
                +"+password: "+secret+" with spaces\n"
                +"+String password = \"first\\\""+secret+"\"; // TODO\n"
                +"+password: $"+"{ENV_NAME:-"+secret+"}\n";
        String masked=SecretRedactor.redact(text);
        assertThat(masked).doesNotContain(secret,"with spaces","first\\\"");
        assertThat(masked.lines().count()).isEqualTo(text.lines().count());
        assertThat(masked.lines()).allMatch(line->line.startsWith("+")&&line.contains(SecretRedactor.MARKER));
        assertThat(masked).contains("// TODO");
        assertThat(SecretRedactor.redact(masked)).isEqualTo(masked);
    }
    @Test void masksYamlBlockScalarsAndQuotedConcatenation(){
        String secret="SYNTHETIC"+"MULTILINE";
        String diff="+password: |\n+  "+secret+" first\n+  "+secret+" second\n+other: visible\n";
        String masked=SecretRedactor.redact(diff);
        assertThat(masked).doesNotContain(secret).contains("+other: visible");
        assertThat(masked.lines().count()).isEqualTo(diff.lines().count());
        assertThat(SecretRedactor.redact("+String password = \"prefix\" + \""+secret+"\";")).doesNotContain(secret);
    }
    @Test void onlyAllowsCompleteSafeEnvironmentReferences(){
        String text="+String apiKey = System.getenv(\"LLM_API_KEY\");\n"
                +"+password: $"+"{ONLY_ENV}\n"
                +"+token = process.env.TOKEN;\n"
                +"+export API_KEY=$ONLY_ENV\n";
        assertThat(SecretRedactor.redact(text)).isEqualTo(text);
        String secret="SYNTHETIC"+"FALLBACK";
        assertThat(SecretRedactor.redact("+password=System.getenv(\"ONLY_ENV\") + \""+secret+"\"")).doesNotContain(secret);
    }
}
