<div align="center">

<img src="../icons/icon.png" alt="MonCloudi" width="110" />

# MonCloudi

**Seu reprodutor multimídia completo para Filmes, Séries, Animes e TV ao vivo**  
*Disponível para Windows, macOS, Linux e Android TV / Google TV / Fire TV — mesma interface do PC em todas as telas*

[![Última versão](https://img.shields.io/github/v/release/Nikola17/MonCloudi?style=for-the-badge&color=3D50FA&label=%C3%9Altima%20vers%C3%A3o)](https://github.com/Nikola17/MonCloudi/releases/latest)
[![Licença](https://img.shields.io/badge/Licen%C3%A7a-GPL--3.0-22C55E?style=for-the-badge)](https://github.com/Nikola17/MonCloudi)
[![Plataformas](https://img.shields.io/badge/Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20Android%20TV%20%7C%20Samsung%20TizenOS-1F2232?style=for-the-badge)](https://github.com/Nikola17/MonCloudi/releases/latest)

### [⬇️ Baixar a última versão](https://github.com/Nikola17/MonCloudi/releases/latest)

---

**🌐 Idiomas / Languages**  
[🇫🇷 Français](../README.md) · [🇬🇧 English](README.en.md) · [🇪🇸 Español](README.es.md) · [🇨🇳 中文](README.zh.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇸🇦 العربية](README.ar.md) · **🇵🇹 Português** · [🇷🇺 Русский](README.ru.md) · [🇩🇪 Deutsch](README.de.md) · [🇯🇵 日本語](README.ja.md)

</div>

---

## ✨ Prévia

<div align="center">
  <img src="screenshots/home.jpg" alt="Início MonCloudi" width="49%" />
  <img src="screenshots/details.jpg" alt="Detalhes" width="49%" />
  <img src="screenshots/tvguide.jpg" alt="Guia de TV IPTV" width="49%" />
  <img src="screenshots/profiles.jpg" alt="Perfis e 32 avatares" width="49%" />
  <br />
  <sub>Capturas ilustradas com filmes livres <a href="https://studio.blender.org/films/">Blender Open Movies</a> (<a href="https://creativecommons.org/licenses/by/4.0/">CC-BY</a>) e canais de demonstração fictícios.</sub>
</div>

### Principais recursos
- **Perfis estilo Netflix (32 avatares ilustrados)**: cada pessoa da família tem favoritos, histórico, retomada de reprodução e controle parental próprios (perfil infantil + PIN).
- **Reprodutor integrado universal**: `mpv` no PC e **ExoPlayer (Media3)** no Android TV (MKV, MP4, HLS, MPEG-TS, múltiplos áudios, legendas SRT/VTT/ASS).
- **Elenco com fotos e filmografia**: funciona automaticamente sem nenhuma chave de API.
- **Múltiplas fontes**: extensões **CloudStream** (`.cs3`), addons **Stremio** e contas **IPTV** (Xtream Codes + M3U + Guia EPG).

---

## 📦 Qual arquivo baixar?

| Dispositivo | Arquivo ou método | Link rápido |
|---|---|---|
| **📺 Android TV / Google TV / Fire TV** | Código **Downloader**: **`6457919`** | [Baixar APK TV](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-android-tv.apk) |
| **📺 Samsung Smart TV (TizenOS)** | Pacote .wgt + Modo Desenvolvedor | [Baixar .wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt) · [Guia](SAMSUNG_TIZEN.md) |
| **💻 Windows 10 / 11** | `MonCloudi-x.y.z-setup.exe` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🍎 macOS** | `MonCloudi-x.y.z-macos-arm64.dmg` ou `-x64.dmg` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |
| **🐧 Linux (64 bits)** | `.deb`, `.rpm`, `.AppImage` ou `.tar.xz` | [Página de Releases](https://github.com/Nikola17/MonCloudi/releases/latest) |

---

## 🚀 Guia de instalação simples passo a passo

### 📺 Android TV / Google TV / Fire TV (mais fácil: usando código)

1. Instale o aplicativo gratuito **[Downloader by AFTVnews](https://play.google.com/store/apps/details?id=com.esaba.downloader)** na loja da sua TV.
2. **Autorize fontes desconhecidas para o Downloader** *(apenas na primeira vez)*:
   - **Android TV / Google TV**: *Configurações → Apps → Acesso especial → Instalar apps desconhecidos → Downloader → **Ativar***.
   - **Fire TV**: *Configurações → Meu Fire TV → Opções do desenvolvedor → Instalar apps desconhecidos → Downloader → **Ativar*** *(se não aparecer, abra «Sobre» e clique 7 vezes no nome do seu Fire TV)*.
3. Abra o **Downloader**, digite este código e clique em **Go**:

```text
6457919
```
*(Ou o link curto `aftv.news/6457919`)*

4. O download inicia automaticamente → clique em **Instalar** → **Abrir**. *(O código **`6457919`** é permanente e sempre baixa a última versão.)*

---



### 📺 Samsung Smart TV (TizenOS 4.0+)

Interface idêntica ao PC, player nativo **Samsung AVPlay 4K**, **sincronização de conta Stremio por QR Code**, IPTV e Guia de TV EPG.

1. Abra **Apps** na TV Samsung, digite **12345**, ative o **Modo Desenvolvedor**, insira o IP do PC e reinicie a TV.
2. Baixe **[MonCloudi-samsung-tizen.wgt](https://github.com/Nikola17/MonCloudi/releases/latest/download/MonCloudi-samsung-tizen.wgt)** e instale via **Tizen Studio** ou nossos scripts ([Guia completo](SAMSUNG_TIZEN.md)).

---

### 💻 Windows, 🍎 macOS e 🐧 Linux

- **Windows**: baixe e execute `MonCloudi-x.y.z-setup.exe` (`mpv` + Java inclusos). Se surgir a tela azul *SmartScreen*, clique em **Mais informações → Executar assim mesmo**.
- **macOS**: abra o `.dmg`, arraste para *Aplicativos*, instale `brew install mpv` e no primeiro acesso clique com o **botão direito → Abrir**.
- **Linux**: instale `mpv` e use o pacote `.deb`, `.rpm` ou `.AppImage`.

---

## 🧩 Como instalar extensões e fontes (Addons)

> [!WARNING]
> **AVISO IMPORTANTE — LINKS EXTERNOS E INDEPENDENTES**  
> **O MonCloudi é um reprodutor vazio**: não hospeda, não fornece nem pré-instala filmes, séries, canais ou extensões.  
> **Os sites listados abaixo NÃO FAZEM PARTE do MonCloudi.** São sites comunitários **100% externos e independentes**, sem vínculo, hospedagem ou controle pelo desenvolvedor do MonCloudi. Cada usuário é responsável pelas fontes que escolher adicionar.

| Idioma | Tipo | Site comunitário *(externo ao MonCloudi)* | Dispositivos |
|---|---|---|---|
| 🇫🇷 **Francês** | Addons **Stremio** FR | [stremiofr.me](https://stremiofr.me/) | PC, Android TV |
| 🇫🇷 **Francês** e 🌍 **Multi** | Repositórios **CloudStream** (`.cs3`) | [cloudstreamrepo.com](https://cloudstreamrepo.com/) | PC, Android TV |
| 🌍 **Internacional / Todos os idiomas** | Wiki **CloudStream** por idioma | [cloudstream.miraheze.org/wiki/List_of_extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) | PC, Android TV |
| 🌍 **Internacional / Todos os idiomas** | Catálogo mundial **Stremio** | [stremio-addons.net](https://stremio-addons.net/) | PC, Android TV |

- **CloudStream (PC e Android TV)**: *Addons → CloudStream → Adicionar repositório* → cole o link (`repo.json`, `cloudstreamrepo://` ou código curto) → **Instalar**.
- **Stremio (PC e Android TV)**: copie o link terminado em **`manifest.json`** → *Addons → Stremio → Adicionar addon*.
- **IPTV (PC e Android TV)**: *Addons → IPTV → Adicionar conta* → **Xtream Codes** ou playlist **.m3u**.

<p align="center">
  <img src="screenshots/extensions.jpg" alt="Central unificada de Addons MonCloudi" width="85%" />
</p>

---

## 🛠️ Documentação técnica e Licença

- **Desenvolvedores**: [DEVELOPMENT.md](DEVELOPMENT.md) · **Licença**: GPL-3.0.
