"""Plays each file or URL through a libmpv build (silent output) and fails unless every one decodes to the end."""
import ctypes
import os
import sys

EVENT_SHUTDOWN, EVENT_END_FILE, EVENT_FILE_LOADED = 1, 7, 8
END_EOF = 0


class Event(ctypes.Structure):
    _fields_ = [("event_id", ctypes.c_int), ("error", ctypes.c_int), ("reply_userdata", ctypes.c_uint64), ("data", ctypes.c_void_p)]


class EndFile(ctypes.Structure):
    _fields_ = [("reason", ctypes.c_int), ("error", ctypes.c_int), ("playlist_entry_id", ctypes.c_int64)]


mpv = ctypes.CDLL(os.path.abspath(sys.argv[1]))
mpv.mpv_create.restype = ctypes.c_void_p
mpv.mpv_initialize.argtypes = [ctypes.c_void_p]
mpv.mpv_set_option_string.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_char_p]
mpv.mpv_command.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_char_p)]
mpv.mpv_wait_event.argtypes = [ctypes.c_void_p, ctypes.c_double]
mpv.mpv_wait_event.restype = ctypes.POINTER(Event)
mpv.mpv_get_property_string.argtypes = [ctypes.c_void_p, ctypes.c_char_p]
mpv.mpv_get_property_string.restype = ctypes.c_void_p
mpv.mpv_free.argtypes = [ctypes.c_void_p]
mpv.mpv_terminate_destroy.argtypes = [ctypes.c_void_p]
mpv.mpv_error_string.restype = ctypes.c_char_p


def prop(handle, name):
    p = mpv.mpv_get_property_string(handle, name.encode())
    if not p:
        return None
    try:
        return ctypes.cast(p, ctypes.c_char_p).value.decode()
    finally:
        mpv.mpv_free(p)


def play(target):
    handle = mpv.mpv_create()
    for k, v in {"ao": "null", "video": "no", "audio-display": "no", "config": "no", "terminal": "no", "idle": "yes"}.items():
        mpv.mpv_set_option_string(handle, k.encode(), v.encode())
    assert mpv.mpv_initialize(handle) >= 0, "mpv_initialize failed"
    args = (ctypes.c_char_p * 3)(b"loadfile", target.encode(), None)
    mpv.mpv_command(handle, args)
    codec = None
    try:
        while True:
            event = mpv.mpv_wait_event(handle, 30).contents
            if event.event_id == 0:
                return f"timeout ({codec})"
            if event.event_id == EVENT_FILE_LOADED:
                codec = prop(handle, "audio-codec-name")
            if event.event_id == EVENT_END_FILE:
                end = ctypes.cast(event.data, ctypes.POINTER(EndFile)).contents
                if end.reason == END_EOF and codec:
                    return None
                return f"end reason {end.reason}, error {mpv.mpv_error_string(end.error).decode()}, codec {codec}"
    finally:
        mpv.mpv_terminate_destroy(handle)


failed = False
for target in sys.argv[2:]:
    problem = play(target)
    print(("FAIL " if problem else "ok   ") + target + (f": {problem}" if problem else ""))
    failed |= problem is not None
sys.exit(1 if failed else 0)
