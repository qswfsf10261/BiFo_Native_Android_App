# BiFo Remote · 一對一飛輪傳輸

## 使用者只做兩步

1. 把管理者提供的 BiFo-Clients.zip 解壓縮。A 電腦點 Send.url 取得 8 碼，私下交給 B。
2. B 電腦點 Receive.url，輸入配對碼按「連線」。每秒更新轉速、功率、心率、筆數和原始 JSON。按「結束並返回」即可結束。請保持分頁開啟。手機可直接使用管理者分享的兩個網頁連結，存成主畫面捷徑。

Send.url 是示範發送器。實際飛輪改用下方 Python 來源，接收端仍用 Receive.url。兩者請擇一發送。瀏覽器背景分頁、休眠與網路中斷可能暫停更新。

## 先在同一台 Windows 試用（原始碼包）

建議安裝 Python 3.12，解壓後雙擊 LOCAL_TEST.bat。首次需連網下載套件。自動開兩個分頁，用上述方式配對，結束後在黑色視窗按 Ctrl+C。8765 須未占用。本機下載的捷徑僅限這台電腦，請勿分發。跨網路必須先完成一次部署。

## 管理者一次性部署（原始碼包）

1. 在 GitHub 建立自己的私有儲存庫，將解壓後的檔案放在儲存庫最外層，確認 render.yaml、server.py、index.html、README.md、client.py 和 requirements.txt 都在同一層。不要上傳 .venv、金鑰、真實運動紀錄或原始 ZIP。
2. 登入 https://dashboard.render.com/ 選 New → Blueprint，授權該儲存庫，選取分支並套用 render.yaml。確認方案與費用後部署。若服務名稱衝突，修改 YAML 的 name 再部署。單一執行個體，單程序。無需另配網域或憑證。
3. 服務顯示 Live 後點 Render 提供的 HTTPS 網址，在首頁按「下載 Windows 捷徑」。伺服器讀取 RENDER_EXTERNAL_URL，自動寫入兩個捷徑與 python/bifo.py。只分發這個 BiFo-Clients.zip。換服務網址時需重新下載和分發。
4. 外網驗收可讓 A 接家中 Wi-Fi、B 接手機熱點。確認 B 的資料序號持續增加，第三個分頁使用相同碼應被拒絕。短暫中斷 B 的網路再恢復，應繼續收到最新數據。若服務重啟或過期，請重新配對。免費服務閒置後可能需約一分鐘喚醒。若網路擋 WSS，請聯絡網管。
5. 若改用自架反向代理，設定伺服器 PUBLIC_URL 為正式 HTTPS 來源（不含路徑、尾斜線），代理須支援 WebSocket Upgrade，外部只能經 TLS 存取。未設定時僅監聽本機。

## Python 串接（使用部署後下載包的 python 目錄）

安裝依賴「py -m pip install -r requirements.txt」。在此目錄執行「py bifo.py」即可輸入配對碼並列印 JSON。若有程式持續輸出每行一筆 JSON 物件，可在 cmd.exe 執行「py my_source.py | py bifo.py send」。配對碼顯示於標準錯誤輸出。即時來源優先採用以下回呼，避免管線累積舊資料。

發送端把原本的最新一筆統一資料交給 source，搭配最新資料快取或 asyncio.Queue。以下示例可獨立執行，請把回傳值替換成你的資料。
    
    import asyncio, bifo
    async def source():
        await asyncio.sleep(1)
        return {"device_id":"bike-01","source_type":"bike","data":{"rpm":87,"power":160}}
    asyncio.run(bifo.connect(source=source))

接收端可在 sink 內呼叫現有接收函式。此版未直接修改舊版 BiFo 或自動寫資料庫。

    import asyncio, bifo
    async def sink(packet):
        print(packet)
    asyncio.run(bifo.connect(code=input("配對碼 "), sink=sink))

## 限制與檢查

- 配對碼 5 分鐘內只能加入一次。重連憑證只留在記憶體。網路中斷後從伺服器偵測離線起保留 120 秒。重整、關閉、服務重啟或更換裝置，請重新配對。只傳即時值，不保證送達或補傳。每則訊息含外層限制 16 KiB，間隔少於 40 ms 的資料可能略過。
- 公開測試服務，知道有效碼的第一人即可接收。不要公開配對碼。WSS 加密兩段傳輸，Relay 可讀取內容。未提供端對端加密、帳號管理或永久歷史資料。先用模擬資料驗收，正式使用個人資料前需額外存取控制與隱私評估。每分鐘每個來源位址最多 30 次握手申請、全站 240 次，代理共用 IP 可能合併計算。
- 伺服器須持續運行。官方說明 https://render.com/docs/websocket 、https://render.com/docs/free 及 https://render.com/docs/environment-variables 。
- 開發測試可先執行 python server.py，再於另一終端執行 python test.py 和 node test.mjs（Node 24）。後者以模擬 DOM 執行網頁腳本和真實本機 WebSocket，不驗證實際排版。
