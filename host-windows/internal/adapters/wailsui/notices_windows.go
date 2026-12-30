//go:build windows

package wailsui

import (
	"cmp"
	"context"
	"log"
	"runtime"
	"strings"

	"github.com/wailsapp/wails/v3/pkg/application"
	"github.com/wailsapp/wails/v3/pkg/services/notifications"

	"lazy-remote/host-windows/internal/window"
)

// refKey is where a notice carries its Ref, to come back with a click.
const refKey = "ref"

// waitingNotices is how many notices may wait for the one being shown. They only pile up while Windows doesn't answer.
const waitingNotices = 8

// threadTries is how many threads are tried for the notices.
const threadTries = 32

// notify shows a notice. The notices only start with the first one: starting them writes in the registry.
func (u *UI) notify(notice window.Notice) {
	if !u.noticesTried {
		u.startNotices()
	}
	if u.notices == nil {
		return
	}
	select {
	case u.notices <- notice:
	default:
		log.Print("window: a notice was dropped: Windows is not showing the ones before it")
	}
}

func (u *UI) startNotices() {
	u.noticesTried = true
	service := notifications.New()
	service.OnNotificationResponse(u.noticeClicked)
	if err := service.ServiceStartup(context.Background(), application.ServiceOptions{}); err != nil {
		log.Printf("window: the notices of Windows did not start: %s", private(err.Error()))
	} else {
		notices := make(chan window.Notice, waitingNotices)
		u.notices = notices
		go func() {
			if !onFreeThread(func() { showNotices(service, notices) }) {
				log.Print("window: the notices of Windows did not start: every thread has COM started")
				for range notices { // so that they don't pile up, as if Windows were only slow
				}
			}
		}()
	}
	if u.config.OnNoticesReady != nil {
		u.config.OnNoticesReady()
	}
}

// onFreeThread starts work in a thread where nothing started COM yet, which stays only for it, and reports whether it
// found one. The library starts the runtime of Windows in the thread of its first notice. In one where a driver, or a
// program that enters all the others, had started COM, it loses that notice, and the second one can end the program.
func onFreeThread(work func()) bool {
	found, release := make(chan bool), make(chan struct{})
	defer close(release) // until here, the threads that did not serve are held, so that each try gets another one
	for range threadTries {
		go func() {
			runtime.LockOSThread()
			if comStarted() {
				found <- false
				<-release
				runtime.UnlockOSThread()
				return
			}
			found <- true
			work()
		}()
		if <-found {
			return true
		}
	}
	return false
}

// showNotices shows the notices one at a time, until the program ends. Two at once would meet in the library: the
// second one doesn't wait for the runtime of Windows that the first one starts, and both write the same file, with
// their icon.
func showNotices(service *notifications.NotificationService, notices <-chan window.Notice) {
	for notice := range notices {
		send(service, notice)
	}
}

func send(service *notifications.NotificationService, notice window.Notice) {
	options := notifications.NotificationOptions{
		ID:    notice.Ref,
		Title: cmp.Or(plain(notice.Title), appName),
		Body:  plain(notice.Text),
		Data:  map[string]any{refKey: notice.Ref},
	}
	var err error
	if len(notice.Buttons) == 0 {
		err = service.SendNotification(options)
	} else {
		var category notifications.NotificationCategory
		var actions []string
		for _, button := range notice.Buttons {
			actions = append(actions, button.Action)
			category.Actions = append(category.Actions,
				notifications.NotificationAction{ID: button.Action, Title: plain(button.Label)})
		}
		category.ID = strings.Join(actions, ",")
		options.CategoryID = category.ID
		// Wails only shows buttons it knows. The category is kept in the registry, and a failure to write it there
		// doesn't keep this run from using it.
		if err := service.RegisterNotificationCategory(category); err != nil {
			log.Printf("window: keep the buttons of a notice: %s", private(err.Error()))
		}
		err = service.SendNotificationWithActions(options)
	}
	if err != nil {
		log.Printf("window: show a notice: %s", private(err.Error()))
	}
}

// plain takes out the characters above U+FFFF: go-ole measures a string by its characters, not its UTF-16 units, so one
// of them breaks the notice (wailsapp/wails#6637). The caller leaves none; this keeps a notice from ever being lost.
func plain(text string) string {
	return strings.Map(func(r rune) rune {
		if r > 0xFFFF {
			return -1
		}
		return r
	}, text)
}

// noticeClicked also gets the clicks on notices of earlier runs, whose Ref no one knows.
func (u *UI) noticeClicked(result notifications.NotificationResult) {
	if result.Error != nil {
		log.Print("window: a click on a notice could not be read")
		return
	}
	action := result.Response.ActionIdentifier
	if action == notifications.DefaultActionIdentifier {
		action = ""
	}
	ref, _ := result.Response.UserInfo[refKey].(string)
	if events := u.bound(); events != nil {
		events.NoticeClicked(ref, action)
	}
}
