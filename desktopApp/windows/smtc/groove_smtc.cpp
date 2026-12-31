#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <roapi.h>
#include <winstring.h>
#include <wrl.h>
#include <wrl/event.h>
#include <windows.media.h>
#include <systemmediatransportcontrolsinterop.h>
#include <windows.storage.h>
#include <windows.storage.streams.h>
#include <windows.foundation.h>

#include <atomic>
#include <mutex>
#include <string>
#include <thread>

using namespace Microsoft::WRL;
using namespace ABI::Windows::Media;
using namespace ABI::Windows::Storage;
using namespace ABI::Windows::Storage::Streams;
using namespace ABI::Windows::Foundation;

namespace {

constexpr UINT WM_SMTC_UPDATE = WM_APP + 1;
constexpr UINT WM_SMTC_QUIT = WM_APP + 2;

enum SmtcButton {
    BTN_PLAY = 0,
    BTN_PAUSE = 1,
    BTN_NEXT = 2,
    BTN_PREVIOUS = 3,
    BTN_STOP = 4,
};

typedef void(__stdcall* SmtcButtonCallback)(int button);

struct PendingState {
    bool statusDirty = false;
    int status = 0;
    bool canNext = false;
    bool canPrev = false;

    bool metaDirty = false;
    std::wstring title;
    std::wstring artist;
    std::wstring album;
    std::wstring coverPath;

    bool timelineDirty = false;
    long long positionMs = 0;
    long long durationMs = 0;
};

struct SmtcContext {
    SmtcButtonCallback callback = nullptr;
    std::thread worker;
    std::mutex mutex;
    PendingState pending;
    HWND hwnd = nullptr;
    HANDLE readyEvent = nullptr;
    std::atomic<bool> ok{false};
    ComPtr<ISystemMediaTransportControls> smtc;
    EventRegistrationToken buttonToken{};
    bool hasButtonToken = false;
    std::wstring lastCoverPath;
};

HSTRING makeHString(const std::wstring& s) {
    HSTRING out = nullptr;
    WindowsCreateString(s.c_str(), static_cast<UINT32>(s.size()), &out);
    return out;
}

void setThumbnailFromFile(ComPtr<ISystemMediaTransportControlsDisplayUpdater> updater, const std::wstring& path) {
    if (path.empty()) {
        updater->put_Thumbnail(nullptr);
        return;
    }
    ComPtr<IStorageFileStatics> fileStatics;
    HSTRING fileClass = makeHString(RuntimeClass_Windows_Storage_StorageFile);
    HRESULT hr = RoGetActivationFactory(fileClass, IID_PPV_ARGS(&fileStatics));
    WindowsDeleteString(fileClass);
    if (FAILED(hr) || !fileStatics) return;

    ComPtr<IAsyncOperation<StorageFile*>> op;
    HSTRING hPath = makeHString(path);
    hr = fileStatics->GetFileFromPathAsync(hPath, &op);
    WindowsDeleteString(hPath);
    if (FAILED(hr) || !op) return;

    auto completed = Callback<IAsyncOperationCompletedHandler<StorageFile*>>(
        [updater](IAsyncOperation<StorageFile*>* asyncOp, AsyncStatus status) -> HRESULT {
            if (status != AsyncStatus::Completed) return S_OK;
            ComPtr<IStorageFile> file;
            if (FAILED(asyncOp->GetResults(&file)) || !file) return S_OK;

            ComPtr<IRandomAccessStreamReferenceStatics> streamStatics;
            HSTRING streamClass = makeHString(RuntimeClass_Windows_Storage_Streams_RandomAccessStreamReference);
            HRESULT hr2 = RoGetActivationFactory(streamClass, IID_PPV_ARGS(&streamStatics));
            WindowsDeleteString(streamClass);
            if (FAILED(hr2) || !streamStatics) return S_OK;

            ComPtr<IRandomAccessStreamReference> streamRef;
            if (SUCCEEDED(streamStatics->CreateFromFile(file.Get(), &streamRef)) && streamRef) {
                updater->put_Thumbnail(streamRef.Get());
                updater->Update();
            }
            return S_OK;
        });
    op->put_Completed(completed.Get());
}

void applyPending(SmtcContext* ctx) {
    if (!ctx || !ctx->smtc) return;
    PendingState copy;
    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        copy = ctx->pending;
        ctx->pending.statusDirty = false;
        ctx->pending.metaDirty = false;
        ctx->pending.timelineDirty = false;
    }

    if (copy.statusDirty) {
        MediaPlaybackStatus st = MediaPlaybackStatus_Closed;
        switch (copy.status) {
            case 1: st = MediaPlaybackStatus_Stopped; break;
            case 2: st = MediaPlaybackStatus_Playing; break;
            case 3: st = MediaPlaybackStatus_Paused; break;
            default: st = MediaPlaybackStatus_Closed; break;
        }
        ctx->smtc->put_IsEnabled(copy.status != 0 ? TRUE : FALSE);
        ctx->smtc->put_PlaybackStatus(st);
        ctx->smtc->put_IsPlayEnabled(TRUE);
        ctx->smtc->put_IsPauseEnabled(TRUE);
        ctx->smtc->put_IsStopEnabled(TRUE);
        ctx->smtc->put_IsNextEnabled(copy.canNext ? TRUE : FALSE);
        ctx->smtc->put_IsPreviousEnabled(copy.canPrev ? TRUE : FALSE);
    }

    if (copy.metaDirty) {
        ComPtr<ISystemMediaTransportControlsDisplayUpdater> updater;
        if (SUCCEEDED(ctx->smtc->get_DisplayUpdater(&updater)) && updater) {
            updater->put_Type(MediaPlaybackType_Music);
            ComPtr<IMusicDisplayProperties> music;
            if (SUCCEEDED(updater->get_MusicProperties(&music)) && music) {
                HSTRING hTitle = makeHString(copy.title);
                HSTRING hArtist = makeHString(copy.artist);
                HSTRING hAlbum = makeHString(copy.album);
                music->put_Title(hTitle);
                music->put_Artist(hArtist);
                ComPtr<IMusicDisplayProperties2> music2;
                if (SUCCEEDED(music.As(&music2)) && music2) {
                    music2->put_AlbumTitle(hAlbum);
                }
                WindowsDeleteString(hTitle);
                WindowsDeleteString(hArtist);
                WindowsDeleteString(hAlbum);
            }
            if (copy.coverPath != ctx->lastCoverPath) {
                ctx->lastCoverPath = copy.coverPath;
                setThumbnailFromFile(updater, copy.coverPath);
            }
            updater->Update();
        }
    }

    if (copy.timelineDirty) {
        ComPtr<ISystemMediaTransportControls2> smtc2;
        if (SUCCEEDED(ctx->smtc.As(&smtc2)) && smtc2) {
            ComPtr<ISystemMediaTransportControlsTimelineProperties> timeline;
            HSTRING tlClass = makeHString(RuntimeClass_Windows_Media_SystemMediaTransportControlsTimelineProperties);
            if (SUCCEEDED(RoActivateInstance(tlClass, reinterpret_cast<IInspectable**>(timeline.GetAddressOf()))) && timeline) {
                TimeSpan start{0};
                TimeSpan end{copy.durationMs > 0 ? copy.durationMs * 10000LL : 0};
                TimeSpan pos{copy.positionMs > 0 ? copy.positionMs * 10000LL : 0};
                timeline->put_StartTime(start);
                timeline->put_MinSeekTime(start);
                timeline->put_EndTime(end);
                timeline->put_MaxSeekTime(end);
                timeline->put_Position(pos);
                smtc2->UpdateTimelineProperties(timeline.Get());
            }
            WindowsDeleteString(tlClass);
        }
    }
}

LRESULT CALLBACK smtcWndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    auto* ctx = reinterpret_cast<SmtcContext*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
    if (msg == WM_SMTC_UPDATE) {
        applyPending(ctx);
        return 0;
    }
    if (msg == WM_SMTC_QUIT) {
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wp, lp);
}

void workerMain(SmtcContext* ctx) {
    HRESULT roHr = RoInitialize(RO_INIT_SINGLETHREADED);
    const bool roInit = SUCCEEDED(roHr);

    const wchar_t* clsName = L"GrooveSmtcHostWindow";
    WNDCLASSW wc{};
    wc.lpfnWndProc = smtcWndProc;
    wc.hInstance = GetModuleHandleW(nullptr);
    wc.lpszClassName = clsName;
    RegisterClassW(&wc);

    HWND hwnd = CreateWindowExW(
        0, clsName, L"Groove", WS_OVERLAPPED,
        0, 0, 0, 0, nullptr, nullptr, wc.hInstance, nullptr);
    ctx->hwnd = hwnd;
    if (hwnd) {
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(ctx));

        ComPtr<ISystemMediaTransportControlsInterop> interop;
        HSTRING smtcClass = makeHString(RuntimeClass_Windows_Media_SystemMediaTransportControls);
        HRESULT hr = RoGetActivationFactory(smtcClass, IID_PPV_ARGS(&interop));
        WindowsDeleteString(smtcClass);
        if (SUCCEEDED(hr) && interop) {
            hr = interop->GetForWindow(hwnd, IID_PPV_ARGS(&ctx->smtc));
            if (SUCCEEDED(hr) && ctx->smtc) {
                auto handler = Callback<ITypedEventHandler<SystemMediaTransportControls*, SystemMediaTransportControlsButtonPressedEventArgs*>>(
                    [ctx](ISystemMediaTransportControls*, ISystemMediaTransportControlsButtonPressedEventArgs* args) -> HRESULT {
                        if (!args || !ctx->callback) return S_OK;
                        SystemMediaTransportControlsButton btn;
                        if (FAILED(args->get_Button(&btn))) return S_OK;
                        switch (btn) {
                            case SystemMediaTransportControlsButton_Play: ctx->callback(BTN_PLAY); break;
                            case SystemMediaTransportControlsButton_Pause: ctx->callback(BTN_PAUSE); break;
                            case SystemMediaTransportControlsButton_Next: ctx->callback(BTN_NEXT); break;
                            case SystemMediaTransportControlsButton_Previous: ctx->callback(BTN_PREVIOUS); break;
                            case SystemMediaTransportControlsButton_Stop: ctx->callback(BTN_STOP); break;
                            default: break;
                        }
                        return S_OK;
                    });
                if (SUCCEEDED(ctx->smtc->add_ButtonPressed(handler.Get(), &ctx->buttonToken))) {
                    ctx->hasButtonToken = true;
                }
                ctx->ok.store(true);
            }
        }
    }

    SetEvent(ctx->readyEvent);

    if (ctx->ok.load()) {
        MSG msg;
        while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }

    if (ctx->smtc) {
        if (ctx->hasButtonToken) {
            ctx->smtc->remove_ButtonPressed(ctx->buttonToken);
            ctx->hasButtonToken = false;
        }
        ctx->smtc->put_IsEnabled(FALSE);
        ctx->smtc.Reset();
    }
    if (hwnd) {
        DestroyWindow(hwnd);
        ctx->hwnd = nullptr;
    }
    if (roInit) RoUninitialize();
}

} // namespace

extern "C" {

__declspec(dllexport) void* __stdcall smtc_create(SmtcButtonCallback callback) {
    auto* ctx = new SmtcContext();
    ctx->callback = callback;
    ctx->readyEvent = CreateEventW(nullptr, TRUE, FALSE, nullptr);
    ctx->worker = std::thread(workerMain, ctx);
    WaitForSingleObject(ctx->readyEvent, 3000);
    CloseHandle(ctx->readyEvent);
    ctx->readyEvent = nullptr;
    if (!ctx->ok.load()) {
        if (ctx->worker.joinable()) ctx->worker.join();
        delete ctx;
        return nullptr;
    }
    return ctx;
}

__declspec(dllexport) void __stdcall smtc_set_status(void* handle, int status, int canNext, int canPrev) {
    auto* ctx = static_cast<SmtcContext*>(handle);
    if (!ctx || !ctx->hwnd) return;
    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        ctx->pending.status = status;
        ctx->pending.canNext = canNext != 0;
        ctx->pending.canPrev = canPrev != 0;
        ctx->pending.statusDirty = true;
    }
    PostMessageW(ctx->hwnd, WM_SMTC_UPDATE, 0, 0);
}

__declspec(dllexport) void __stdcall smtc_set_metadata(
    void* handle,
    const wchar_t* title,
    const wchar_t* artist,
    const wchar_t* album,
    const wchar_t* coverPath) {
    auto* ctx = static_cast<SmtcContext*>(handle);
    if (!ctx || !ctx->hwnd) return;
    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        ctx->pending.title = title ? title : L"";
        ctx->pending.artist = artist ? artist : L"";
        ctx->pending.album = album ? album : L"";
        ctx->pending.coverPath = coverPath ? coverPath : L"";
        ctx->pending.metaDirty = true;
    }
    PostMessageW(ctx->hwnd, WM_SMTC_UPDATE, 0, 0);
}

__declspec(dllexport) void __stdcall smtc_set_timeline(void* handle, long long positionMs, long long durationMs) {
    auto* ctx = static_cast<SmtcContext*>(handle);
    if (!ctx || !ctx->hwnd) return;
    {
        std::lock_guard<std::mutex> lock(ctx->mutex);
        ctx->pending.positionMs = positionMs;
        ctx->pending.durationMs = durationMs;
        ctx->pending.timelineDirty = true;
    }
    PostMessageW(ctx->hwnd, WM_SMTC_UPDATE, 0, 0);
}

__declspec(dllexport) void __stdcall smtc_destroy(void* handle) {
    auto* ctx = static_cast<SmtcContext*>(handle);
    if (!ctx) return;
    if (ctx->hwnd) PostMessageW(ctx->hwnd, WM_SMTC_QUIT, 0, 0);
    if (ctx->worker.joinable()) ctx->worker.join();
    delete ctx;
}

} // extern "C"
