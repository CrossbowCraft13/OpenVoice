# Contributing to OpenVoice

First off, thank you for considering contributing to OpenVoice. It's because of people like you that this project can become a genuine alternative to proprietary voice assistants.

## Code of Conduct

This project and everyone participating in it is governed by the [OpenVoice Code of Conduct](CODE_OF_CONDUCT.md). By participating, you are expected to uphold this code.

## How Can I Contribute?

### Reporting Bugs

Before creating bug reports, please check the existing issues list. When you create a bug report, include as many details as possible:

- **Use a clear and descriptive title**
- **Describe the exact steps to reproduce the problem**
- **Describe the behavior you observed and why it's wrong**
- **Include screenshots or screen recordings if possible**
- **Include device information** (model, Android version, RAM)
- **Include OpenVoice version and model versions**

### Suggesting Enhancements

Enhancement suggestions are tracked as GitHub issues. When creating one:

- **Use a clear and descriptive title**
- **Provide a step-by-step description of the suggested enhancement**
- **Explain why this enhancement would be useful**
- **List any alternative solutions you've considered**

### Adding a Skill

See [Adding a skill](docs/skills.md).

### Improving Documentation

Documentation improvements are always welcome. You can edit documentation files directly and submit a pull request.

## Development Process

See [Building OpenVoice](docs/building.md) for setup, tests and releases, and [How OpenVoice works](docs/how-it-works.md) for where things are.

### Branch Organization

- `main` — Stable, release-ready code
- `feature/*` — Feature branches (branch from `main`)
- `fix/*` — Bug fix branches
- `release/*` — Release preparation branches

### Pull Request Process

1. Fork the repository
2. Create a feature branch from `main`
3. Make your changes
4. Write or update tests as needed
5. Run all tests locally
6. Ensure lint passes
7. Update documentation if needed
8. Submit a pull request to `main`

### PR Requirements

- All CI checks must pass
- Test coverage should not decrease
- No hardcoded cloud service URLs
- No telemetry or analytics code
- All new features must be local-first
- Documentation must be updated

### Coding Standards

- Follow Kotlin coding conventions
- Use meaningful variable and function names
- Write documentation for public APIs
- Keep functions small and focused
- Prefer immutability
- Handle errors gracefully
- Log with appropriate levels

### Testing Standards

- Unit tests for all business logic
- Instrumentation tests for UI and integration
- Performance benchmarks for critical paths
- Test edge cases and error conditions
- Mock external dependencies in unit tests

## Getting Help

- Open a [Discussion](https://github.com/CrossbowCraft13/openvoice/discussions)
- Join our community chat
- Check the [Documentation](docs/)

## Recognition

Contributors will be recognized in:
- The README contributors section
- Release notes
- Project website

Thank you for helping make OpenVoice a privacy-first, local AI assistant for everyone.
