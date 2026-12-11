# Assinatura de lançamento

Coloque aqui `release.jks` e `keystore.properties` (ambos ignorados pelo git):

```
storeFile=keystore/release.jks
storePassword=SUA_SENHA
keyAlias=kinetrace
keyPassword=SUA_SENHA
```

Gerar uma chave nova:

```
keytool -genkeypair -v -keystore keystore/release.jks -alias kinetrace -keyalg RSA -keysize 4096 -validity 10000
```

Sem esses arquivos, `assembleRelease` assina com a chave de depuração (instalável, mas não aceita na Play Store).
Guarde a keystore com segurança: atualizações do app precisam ser assinadas com a mesma chave.
