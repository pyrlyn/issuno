---
title: Issuno documentation
tags:
  - issuno
  - moc
---

# Issuno documentation

Issuno is a task tracker for people and agents, written in Kotlin/Native. Items are Markdown files
under `.issuno/`; a disposable SQLite index serves queries. This page maps every note in the vault.

## Start here

- [[Overview]]: what Issuno is, what works today and what is planned.
- [[Usage]]: building a binary, first commands, configuration and environment.
- [[cli|CLI contract]]: commands, flags, readiness rules, JSON schemas, exit codes, on-disk format.
- [[mcp|MCP server]]: tools, resources, prompts, permissions and project roots for agents.

## How it is built

- [[Architecture]]: components, read and write paths, locking, the index and degraded mode.
- [[Modules]]: the three Gradle modules, their source sets and files.
- [[Build]]: toolchain, build and test commands, dependency pinning, CI.

## Specification and status

- [[SPEC|Specification]]: the full design, implementation phases M0–M13 and open questions.
- [[requirements-matrix|Requirements matrix]]: one row per requirement group with its accepting
  test and status.
- [[remaining-work|Remaining work]]: open tasks by priority, with links to the work items.

## Decisions

- [[decisions-pending|Decisions pending review]]: implementation choices D1–D19 that wait for the
  owner.
- [[m3-decisions|M3 decisions for the owner]]: the questions behind D11 (claims, merge driver,
  headless sync).

## Repository files

- [README](../README.md): short introduction with build commands.
- [AGENTS.md](../AGENTS.md): rules for working in this repository.
- [.issuno/](../.issuno): the repository's own work items, tracked with Issuno itself.

## Review notes

- [[2026-12-27-review-notes|Review notes (Dec 27)]]: remarks from the review of Dec 27, 2026.
