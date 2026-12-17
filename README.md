# Agente de telefone (Android)

App Android que recebe uma tarefa em texto e controla o telemóvel sozinha: vê o ecrã (captura), pede ao Claude a próxima ação, e toca/desliza/escreve/abre apps, em ciclo, até acabar.

## Como obter o APK (sem Android Studio)

1. Cria conta em github.com e um repositório novo (privado).
2. Envia o conteúdo desta pasta para o repositório (incluindo a pasta escondida `.github`).
   Com git: `git init && git add -A && git commit -m "agente" && git branch -M main && git remote add origin <URL> && git push -u origin main`
3. No GitHub vai ao separador **Actions** > **Build APK** > espera ~5 min > no fim, em **Artifacts**, descarrega `agente-apk` (zip com o `app-debug.apk`).
4. Passa o APK para o telemóvel e instala (permite "instalar de fontes desconhecidas").

## Configurar no telemóvel

1. Abre a app **Agente** > "Ativar o serviço de acessibilidade" > Agente de telefone > liga.
   - Android 13+: se estiver cinzento, vai a Definições > Apps > Agente > menu ⋮ > **Permitir definições restritas**, e repete.
2. Cola a tua **chave da API**. A app deteta o fornecedor pelo prefixo: `xai-...` usa o **Grok** da xAI (modelo automático `grok-4.7`), `gsk_...` usa a **Groq** (modelo automático `qwen/qwen3.8-27b`, o que vê imagens), `sk-ant-...` usa o **Claude** (`claude-sonnet-5-5`). Podes escrever outro modelo no campo "Modelo".
3. Escreve a tarefa, ex.: "Abre a câmara e tira uma selfie" e carrega **Iniciar tarefa**.
4. Há um botão vermelho **■ PARAR** no lado direito do ecrã enquanto o agente trabalha.

## Limites e cuidados

- Só Android 11 ou superior. iPhone/iOS e navegador não deixam controlar outras apps, por isso não dá.
- A chave fica guardada só no teu telemóvel (não está no APK).
- Cada passo envia uma captura do ecrã ao Claude: custa tokens e o conteúdo do ecrã sai do telemóvel. Não uses com apps bancárias ou dados sensíveis.
- Regras de segurança no prompt (não paga, não envia, não apaga, não escreve palavras-passe sem pedido explícito) ajudam mas não são garantia. Fica a vigiar.
- Apps com `FLAG_SECURE` (bancos, algumas apps de vídeo) aparecem pretas na captura.
- Limite de 40 passos por tarefa (`MAX_STEPS` em `PhoneAgent.kt`).

## Onde mexer

- `PhoneAgent.kt`: prompt, ferramentas e loop do agente.
- `AgentService.kt`: capturas, gestos, escrever texto, abrir apps, botão PARAR.
- `Claude.kt`: chamadas às APIs (Claude e Grok).
- O Grok usa `api.x.ai/v1/chat/completions`. Se a xAI mudar esta rota (a documentação já a chama "legacy"), ajusta o URL em `Claude.kt`.
