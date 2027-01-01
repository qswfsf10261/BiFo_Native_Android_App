import socket, threading, webbrowser
from server import app,web
with socket.socket() as s:
    s.bind(('127.0.0.1',8765))
def launch():
    for role in ('send','receive'):
        webbrowser.open_new_tab('http://127.0.0.1:8765/'+role)
threading.Timer(1.5,launch).start()
web.run_app(app,host='127.0.0.1',port=8765)
