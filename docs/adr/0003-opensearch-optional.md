# ADR-003 OpenSearch 可选、PG 全文兜底

## 状态
已接受（骨架阶段）

## 背景
BM25 检索 PG tsvector 已能覆盖中小规模；OpenSearch 擅长复杂过滤与多语言分析。

## 决策
默认 PG tsvector；OpenSearch 作为可选增强，接口层抽象检索端口。

## 备选方案
强依赖 OpenSearch：功能强，但小部署多一个重系统，故障面变大。

## 后果与权衡
小规模部署简单；大流量/复杂检索时平滑启用 OpenSearch，代码不改编排层。
