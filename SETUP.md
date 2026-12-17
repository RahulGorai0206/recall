# Setting up Recall

**Setup:** steps 1–6 below. **How it works:** [flow](#how-it-works), [why each service is needed](#why-each-service-is-needed), [permissions](#permissions).

Use a **new, personal Google Cloud project**. The free database applies to one database per project, and your saved content stays separate from work.

## 1. Create the project (you)
1. Create a project at [console.cloud.google.com](https://console.cloud.google.com/projectcreate) and link a billing account.
2. In **Billing → Budgets & alerts**, add a small budget, such as $5. It emails you; it does not stop spending.

## 2. Get the keys (you)
- **Gemini:** create a key for this project at [aistudio.google.com/apikey](https://aistudio.google.com/apikey). On the free tier Google may use your content to improve its products; on the paid tier it doesn't.
- **Apify (optional):** needed for Instagram photo posts, and as a backup when your phone can't download something. Copy the token from [console.apify.com](https://console.apify.com/settings/integrations).

Don't paste either key into a chat. Step 4 takes them with hidden typing and puts them in Secret Manager.

## 3. Create your app signing key
```bash
keytool -genkeypair -v -keystore android/recall.jks -alias recall -keyalg RSA -keysize 4096 -validity 10000
```
Back up `recall.jks` and its password. Without them you can't update the installed app. Then show its SHA-1 fingerprint:
```bash
keytool -list -v -keystore android/recall.jks -alias recall
```

## 4. Create everything with Terraform
Sign in. The first command is for building the container, the second is for Terraform:
```bash
gcloud auth login
```
```bash
gcloud auth application-default login
```
If you've never used Firebase, open the [Firebase console](https://console.firebase.google.com) once with this account and accept its terms.

Turn on the two services Terraform itself needs:
```bash
gcloud services enable serviceusage.googleapis.com cloudresourcemanager.googleapis.com --project=YOUR_PROJECT_ID
```
Copy `infra/terraform.tfvars.example` to `infra/terraform.tfvars` and fill in the project, your email and `app_sha1`. Set `use_apify = true` if you have an Apify token.

Enter your keys. Typing is hidden, and Terraform never saves them in its state:
```bash
read -rs "TF_VAR_gemini_api_key?Gemini key: " && export TF_VAR_gemini_api_key
```
```bash
read -rs "TF_VAR_apify_token?Apify token: " && export TF_VAR_apify_token
```
**Does the project already have a `(default)` Firestore database?** The `import` block at the top of `infra/firestore.tf` adopts it and leaves its data alone. If the project has no database yet, delete that block so Terraform creates one.

In the same terminal, look at the plan and then approve it:
```bash
cd infra && terraform init && terraform apply
```

## 5. Turn on Google sign-in (you)
Terraform can't do this part. In the [Firebase console](https://console.firebase.google.com), open your project, then **Authentication → Sign-in method → Google → Enable**.

Then, in `infra`, pick up the new sign-in ID and write the app's settings:
```bash
terraform apply
```
```bash
terraform output -raw recall_properties > ../android/recall.properties
```
Check that `GOOGLE_WEB_CLIENT_ID` isn't empty, then add your signing key to the same file:
```
KEYSTORE_FILE=recall.jks
KEYSTORE_PASSWORD=...
KEY_ALIAS=recall
KEY_PASSWORD=...
```

## 6. Build and install
From the main folder:
```bash
cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleRelease
```
Install `android/app/build/outputs/apk/release/app-release.apk` on your phone, sign in, then share a reel to **Save to Recall**.

## Good to know
- **Update the backend:** run `terraform apply`. It rebuilds only if the code changed. You don't need the keys again.
- **Change a key:** set it as in step 4, add 1 to `gemini_key_version` (or `apify_token_version`) in `terraform.tfvars`, then apply. If you add a key in the console instead, deploy a new revision of **both** `recall-api` and `recall-worker`.
- **State file:** `infra/terraform.tfstate` records what Terraform created. Keep it and back it up; it's ignored by git.
- **Removing everything:** `terraform destroy` refuses to delete a bucket that still has your videos, and leaves the database in place.
- **Lost phone:** change `allowed_emails` and apply. The old account is refused straight away; links already issued expire within an hour.
- **Local testing:** `cd backend && .venv/bin/python dev_server.py`, then install the debug build on an emulator. It uses sample data and no sign-in, so never expose it to the internet.

---

# How it works

## Saving something

```mermaid
sequenceDiagram
    actor You
    participant App as Phone app
    participant API as Cloud Run: API
    participant GCS as Cloud Storage
    participant Q as Cloud Tasks
    participant W as Cloud Run: worker
    participant AI as Gemini
    participant DB as Firestore

    You->>App: Share a reel to Recall
    App->>App: Download the video (yt-dlp)
    App->>API: Link and details, with sign-in token
    API->>API: Check token and allowed email
    API->>DB: Create the item
    API-->>App: Upload link, valid for 15 minutes
    App->>GCS: Upload the video directly
    App->>API: Upload finished
    API->>Q: Add a job
    Q->>W: Process this item
    W->>GCS: Read the video
    W->>AI: Transcribe, summarise, create vectors
    W->>DB: Save text, links and vectors
    App->>API: Is it ready?
    API-->>App: Ready, so show "Saved"
```

Not everything takes the full route:
- **YouTube:** the app sends only the link, and Gemini reads the public video directly. No copy goes into Cloud Storage.
- **The phone can't download it** (photo posts, for example): the app sends only the link, and the worker gets the post through Apify. This needs `use_apify = true` and works for Instagram and Facebook.
- **Already saved:** the API recognises the link and returns the existing item.
- **A temporary error:** the queue tries again, up to 5 times in total. Then the item is marked as failed, and you can retry it in the app.

## Asking a question

```mermaid
sequenceDiagram
    actor You
    participant App as Phone app
    participant API as Cloud Run: API
    participant AI as Gemini
    participant DB as Firestore

    You->>App: "Which beaches did I save?"
    App->>API: Question, with sign-in token
    API->>AI: Turn the question into a vector
    API->>DB: Find the 12 closest pieces of text
    API->>AI: Answer using only these pieces
    API->>API: Drop any answer without a real source
    API-->>App: Answer, with its sources
```

Opening a source shows the original link, the storage link (`gs://...`) and the video, which plays through a private link valid for 60 minutes.

# Why each service is needed

| Service | Why it's needed | Without it |
|---|---|---|
| **Cloud Run: API** | The only way in for the app. Checks who you are, creates upload links, answers questions | The app would need direct access to your data |
| **Cloud Run: worker** | Reads content with Gemini, which can take minutes. Private, so nobody outside can trigger it | Saving would keep the app waiting and could time out |
| **Cloud Tasks** | Passes jobs from the API to the worker, two at a time, and retries failures | One temporary Gemini error would lose the item |
| **Firestore** | Holds titles, transcripts, links and the vectors used for search. One free database per project | Nothing to search |
| **Cloud Storage** | Keeps the videos and photos, privately | You'd lose content when the original is deleted |
| **Secret Manager** | Holds the Gemini and Apify keys | Keys would sit in plain settings |
| **Firebase Authentication** | Signs you in with Google and gives the app a token that lasts about an hour | The API couldn't tell you from a stranger |
| **Cloud Build** | Builds the backend container, so you don't need Docker | You'd build and upload it by hand |
| **Artifact Registry** | Stores the built container for Cloud Run. Old versions are cleaned up | Cloud Run would have nothing to run |
| **Budget alert** (optional) | Emails you about unexpected cost | You'd find out from the bill |

Outside Google Cloud: the **Gemini API** does the reading and answering, and **Apify** (optional) is the backup downloader.

### APIs Terraform switches on

| API | Used for |
|---|---|
| `run`, `cloudtasks`, `firestore`, `storage`, `secretmanager`, `cloudbuild`, `artifactregistry` | The services above |
| `firebase`, `identitytoolkit` | Firebase project and Google sign-in |
| `firebaserules` | The rules that block direct database access |
| `apikeys` | The app's restricted Firebase key |
| `iam`, `cloudresourcemanager` | Creating service accounts and granting permissions |
| `iamcredentials` | Signing upload and viewing links without a key file |
| `billingbudgets` | The optional budget alert |

# Permissions

Each part runs as its own service account, with only the access listed here. No key files are created.

| Account | Permission | Applies to | Why |
|---|---|---|---|
| `recall-api` | `datastore.user` | Project's database | Read and write items, run searches |
| | `storage.objectUser` | Media bucket only | Check, show and delete files; its signed links carry this same access |
| | `secretmanager.secretAccessor` | Gemini key only | Turn questions into vectors and answer them |
| | `cloudtasks.enqueuer` | The `recall` queue only | Add jobs |
| | `iam.serviceAccountTokenCreator` | Itself only | Sign upload and viewing links |
| | `iam.serviceAccountUser` | `recall-tasks` only | Create jobs that call the worker as that account |
| `recall-worker` | `datastore.user` | Project's database | Save transcripts and vectors |
| | `storage.objectUser` | Media bucket only | Read uploads, save Apify downloads |
| | `secretmanager.secretAccessor` | Gemini key, and the Apify token if used | Call those services |
| `recall-tasks` | `run.invoker` | The worker only | The only account Terraform allows to call the worker |
| `recall-build` | `cloudbuild.builds.builder` | Project | Build and store the container |

**Everyone else**

| Who | What they can do |
|---|---|
| Anyone on the internet | Reach the API's address. Without sign-in they only get an "I'm running" reply from `/health` |
| Someone signed in with another Google account | Nothing: the API refuses emails not in `allowed_emails` |
| The app on your phone | Call the API as you, and use short-lived links. It holds no Google Cloud key |
| Project owners and editors | Can see or change your data through the Google Cloud console, so be careful who you add |

Cloud Run lets anyone *reach* the API (`allUsers`) because it can't check Firebase sign-ins itself. The backend checks every request instead.

**You** need the Owner role on the project to run Terraform. The optional budget also needs permission to manage budgets on the billing account.
